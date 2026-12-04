-- Сотрудники: три роли из ТЗ + единый журнал действий.

-- Роли: OPERATOR (оператор), SENIOR_OPERATOR (старший), ADMIN (администратор). Прежний SUPPORT = оператор.
alter table admins drop constraint if exists admins_role_check;
update admins set role = 'OPERATOR' where role = 'SUPPORT';
alter table admins add constraint admins_role_check check (role in ('ADMIN', 'SENIOR_OPERATOR', 'OPERATOR'));
alter table admins add column if not exists blocked_reason varchar(500);
alter table admins add column if not exists updated_at timestamp;

-- Единый журнал: кто, что, над каким объектом, что изменилось, когда. Только добавление.
create table if not exists admin_audit
(
    id          bigserial primary key,
    admin_id    bigint references admins (id),
    admin_email varchar(255),
    admin_role  varchar(30),
    action      varchar(50)  not null,
    entity_type varchar(40),
    entity_id   bigint,
    summary     varchar(1000),
    changes     text,
    created_at  timestamp    not null default now()
);
create index if not exists idx_admin_audit_created on admin_audit (created_at desc);
create index if not exists idx_admin_audit_admin on admin_audit (admin_id, created_at desc);
create index if not exists idx_admin_audit_entity on admin_audit (entity_type, entity_id, created_at desc);

-- Журнал нельзя менять и удалять даже прямым запросом приложения
create or replace function admin_audit_readonly() returns trigger as
$$
begin
    raise exception 'admin_audit is append-only';
end;
$$ language plpgsql;
drop trigger if exists trg_admin_audit_readonly on admin_audit;
create trigger trg_admin_audit_readonly
    before update or delete on admin_audit
    for each row execute function admin_audit_readonly();

-- Индексы для Dashboard (счётчики по периодам)
create index if not exists idx_users_created on users (created_at);
create index if not exists idx_resumes_created on resumes (created_at);
create index if not exists idx_vacancies_created on vacancies (created_at);
