-- WORK KG PRO: тарифы 1/3/6 месяцев, продление, бонусы за покупку, реферальные 10%, аналитика, журнал действий админов.

-- Новый тариф SIX_MONTHS (старые значения остаются для истории)
alter table subscriptions drop constraint if exists subscriptions_plan_type_check;
alter table subscriptions add constraint subscriptions_plan_type_check check (plan_type in
    ('THREE_DAYS', 'ONE_WEEK', 'ONE_MONTH', 'THREE_MONTHS', 'SIX_MONTHS'));

alter table payments drop constraint if exists payments_plan_type_check;
alter table payments add constraint payments_plan_type_check check (plan_type in
    ('THREE_DAYS', 'ONE_WEEK', 'ONE_MONTH', 'THREE_MONTHS', 'SIX_MONTHS'));

alter table payments drop constraint if exists payments_status_check;
alter table payments add constraint payments_status_check check (status in
    ('PENDING', 'SUCCESS', 'FAILED', 'EXPIRED', 'CANCELED'));

alter table points_transactions drop constraint if exists points_transactions_type_check;
alter table points_transactions add constraint points_transactions_type_check check (type in
    ('REFERRAL', 'TASK', 'SEARCH_ACCESS', 'ADMIN_GRANT', 'REGISTRATION', 'SUBSCRIPTION', 'REFUND', 'WITHDRAWAL',
     'BOOST', 'DEAL', 'PRO_BONUS', 'REFERRAL_PRO'));

-- Платёж: валюта, итог активации, причина неуспеха
alter table payments add column if not exists currency varchar(3) not null default 'KGS';
alter table payments add column if not exists is_renewal boolean;
alter table payments add column if not exists bonus_points integer;
alter table payments add column if not exists referral_points integer;
alter table payments add column if not exists subscription_id bigint;
alter table payments add column if not exists subscription_end_date timestamp;
alter table payments add column if not exists failure_reason varchar(255);
create index if not exists idx_payments_user_created on payments (user_id, created_at desc);
create index if not exists idx_payments_status_created on payments (status, created_at);

-- Подписка: откуда взялась (оплата / баллы / админ)
alter table subscriptions add column if not exists source varchar(20);
update subscriptions set source = case
    when granted_by_admin is not null then 'ADMIN'
    when payment_id like 'POINTS_PAYMENT_%' then 'POINTS'
    else 'PAYMENT' end
where source is null;
alter table subscriptions add column if not exists updated_at timestamp;
create index if not exists idx_subscriptions_user_active on subscriptions (user_id, is_active, end_date);

-- Бонус и реферальная награда начисляются один раз на платёж: вторая вставка упадёт на уникальном индексе
create unique index if not exists uq_points_pro_reward_per_payment
    on points_transactions (type, related_id)
    where type in ('PRO_BONUS', 'REFERRAL_PRO');

-- Воронка страницы PRO (просмотр, выбор тарифа). Начатые/успешные оплаты считаются по payments.
create table if not exists pro_events
(
    id         bigserial primary key,
    user_id    bigint references users (id) on delete cascade,
    event      varchar(30) not null check (event in ('PAGE_VIEW', 'PLAN_SELECT')),
    plan_type  varchar(30),
    created_at timestamp   not null default now()
);
create index if not exists idx_pro_events_event_created on pro_events (event, created_at);

-- Ручные действия админов с подписками
create table if not exists subscription_admin_actions
(
    id              bigserial primary key,
    admin_id        bigint      references admins (id) on delete set null,
    admin_email     varchar(255),
    user_id         bigint      references users (id) on delete cascade,
    subscription_id bigint,
    action          varchar(20) not null check (action in ('GRANT', 'DEACTIVATE')),
    plan_type       varchar(30),
    days            integer,
    end_date_before timestamp,
    end_date_after  timestamp,
    reason          varchar(500),
    created_at      timestamp   not null default now()
);
create index if not exists idx_sub_admin_actions_created on subscription_admin_actions (created_at desc);
