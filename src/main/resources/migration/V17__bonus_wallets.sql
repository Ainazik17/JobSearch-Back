-- Бонусная система WORK KG перед запуском PRO:
--  * два кошелька: users.balance — выводимые (реферальные) баллы, users.gift_balance — подарочные, только внутри платформы;
--  * новый курс 100 баллов = 10 сом, старые балансы делятся на 2 (денежная стоимость не меняется);
--  * возвраты платежей со списанием начисленных бонусов;
--  * ручная проверка подозрительных и крупных выводов.

-- 1. Кошелёк у каждой операции. Всё, что было до этого, — выводимые баллы (по старым правилам их можно было вывести).
alter table points_transactions add column if not exists wallet varchar(10) not null default 'CASH';
alter table points_transactions drop constraint if exists points_transactions_wallet_check;
alter table points_transactions add constraint points_transactions_wallet_check check (wallet in ('CASH', 'GIFT'));

alter table points_transactions drop constraint if exists points_transactions_type_check;
alter table points_transactions add constraint points_transactions_type_check check (type in
    ('REFERRAL', 'TASK', 'SEARCH_ACCESS', 'ADMIN_GRANT', 'REGISTRATION', 'SUBSCRIPTION', 'REFUND', 'WITHDRAWAL',
     'BOOST', 'DEAL', 'PRO_BONUS', 'REFERRAL_PRO', 'CLAWBACK', 'RATE_CHANGE'));

-- Запрет вывода подарочных баллов на уровне БД: вывод списывает только выводимый кошелёк,
-- бонус за покупку PRO зачисляется только в подарочный, реферальные 10% — только в выводимый.
alter table points_transactions drop constraint if exists points_transactions_wallet_rules_check;
alter table points_transactions add constraint points_transactions_wallet_rules_check check (
    (type <> 'WITHDRAWAL' or wallet = 'CASH')
    and (type <> 'PRO_BONUS' or wallet = 'GIFT')
    and (type <> 'REFERRAL_PRO' or wallet = 'CASH')
);

-- 2. Подарочный баланс
alter table users add column if not exists gift_balance integer not null default 0;

-- 3. Новый курс: 100 баллов = 10 сом (было 100 = 5). Делим выводимые балансы на 2 с округлением вверх
--    (в пользу пользователя), каждое изменение — отдельной строкой истории.
insert into points_transactions (user_id, amount, type, description, wallet, created_at)
select id, -(balance - (balance + 1) / 2), 'RATE_CHANGE',
       'Переход на новый курс 100 баллов = 10 сом: баланс пересчитан, сумма в сомах не изменилась', 'CASH', now()
from users
where balance > 1;
update users set balance = (balance + 1) / 2 where balance > 1;

-- Отрицательных балансов быть не может: обнуляем с записью в истории (обычно таких нет)
insert into points_transactions (user_id, amount, type, description, wallet, created_at)
select id, -balance, 'RATE_CHANGE', 'Корректировка отрицательного баланса при переходе на новый курс', 'CASH', now()
from users
where balance < 0;
update users set balance = 0 where balance < 0;

alter table users drop constraint if exists users_balance_non_negative;
alter table users add constraint users_balance_non_negative check (balance >= 0);
alter table users drop constraint if exists users_gift_balance_non_negative;
alter table users add constraint users_gift_balance_non_negative check (gift_balance >= 0);

-- Ручной запрет реферальных начислений (накрутки, мультиаккаунты)
alter table users add column if not exists referral_blocked boolean not null default false;
alter table users add column if not exists referral_blocked_reason varchar(500);

-- 4. Возвраты платежей
alter table payments drop constraint if exists payments_status_check;
alter table payments add constraint payments_status_check check (status in
    ('PENDING', 'SUCCESS', 'FAILED', 'EXPIRED', 'CANCELED', 'REFUNDED'));
alter table payments add column if not exists refunded_at timestamp;
alter table payments add column if not exists refund_reason varchar(500);
alter table payments add column if not exists refunded_by varchar(255);
-- сколько баллов не удалось списать, потому что пользователь их уже потратил или вывел
alter table payments add column if not exists clawback_shortfall integer;

-- 5. Проверка выводов: REVIEW — ждёт решения администратора, REJECTED — отклонён, баллы возвращены
alter table withdrawals drop constraint if exists withdrawals_status_check;
alter table withdrawals add constraint withdrawals_status_check check (status in
    ('PENDING', 'PROCESSING', 'SUCCEEDED', 'FAILED', 'CANCELED', 'REVIEW', 'REJECTED'));
alter table withdrawals add column if not exists points_amount integer;
alter table withdrawals add column if not exists comment varchar(255);
alter table withdrawals add column if not exists review_reasons varchar(1000);
alter table withdrawals add column if not exists reviewed_by varchar(255);
alter table withdrawals add column if not exists reviewed_at timestamp;
create index if not exists idx_withdrawals_status_created on withdrawals (status, created_at);
create index if not exists idx_withdrawals_phone on withdrawals (recipient_phone);

create index if not exists idx_points_tx_type_created on points_transactions (type, created_at);
