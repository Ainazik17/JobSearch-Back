-- Техническая поддержка: обращения, переписка, вложения, журнал действий операторов.

-- Роль оператора поддержки: доступ только к /api/admin/support/**, без балансов и прочих разделов
alter table admins drop constraint if exists admins_role_check;
alter table admins add constraint admins_role_check check (role in ('ADMIN', 'SUPPORT'));

create table if not exists support_tickets
(
    id                       bigserial primary key,
    user_id                  bigint       not null references users (id),
    category                 varchar(30)  not null check (category in
        ('REGISTRATION', 'VACANCY', 'JOB_SEARCH', 'PAYMENT', 'BONUS', 'WITHDRAWAL', 'ACCOUNT', 'OTHER')),
    status                   varchar(20)  not null default 'NEW' check (status in
        ('NEW', 'IN_PROGRESS', 'WAITING_USER', 'RESOLVED', 'REJECTED')),
    description              text         not null,
    -- снимок контактов на момент обращения (оператор видит, кто писал, даже если профиль изменится)
    user_name                varchar(255),
    user_phone               varchar(50),
    user_username            varchar(255),
    assigned_admin_id        bigint references admins (id),
    created_at               timestamp    not null default now(),
    updated_at               timestamp    not null default now(),
    first_response_at        timestamp,
    resolved_at              timestamp,
    last_user_message_at     timestamp,
    last_operator_message_at timestamp,
    unread_for_user          boolean      not null default false,
    unread_for_operator      boolean      not null default true,
    reopen_count             integer      not null default 0,
    rating                   integer check (rating between 1 and 5),
    rating_comment           varchar(1000),
    rated_at                 timestamp
);
create index if not exists idx_support_tickets_status_created on support_tickets (status, created_at desc);
create index if not exists idx_support_tickets_user on support_tickets (user_id, created_at desc);
create index if not exists idx_support_tickets_assigned on support_tickets (assigned_admin_id, status);
create index if not exists idx_support_tickets_category on support_tickets (category, status);

create table if not exists support_messages
(
    id          bigserial primary key,
    ticket_id   bigint      not null references support_tickets (id),
    author_type varchar(10) not null check (author_type in ('USER', 'OPERATOR', 'SYSTEM')),
    admin_id    bigint references admins (id),
    text        text,
    -- внутренний комментарий операторов: пользователю не показывается
    internal    boolean     not null default false,
    created_at  timestamp   not null default now()
);
create index if not exists idx_support_messages_ticket on support_messages (ticket_id, created_at);

create table if not exists support_attachments
(
    id           bigserial primary key,
    ticket_id    bigint       not null references support_tickets (id),
    message_id   bigint       not null references support_messages (id),
    object_key   varchar(500) not null,
    content_type varchar(100),
    size_bytes   bigint,
    kind         varchar(10)  not null check (kind in ('IMAGE', 'VIDEO')),
    created_at   timestamp    not null default now()
);
create index if not exists idx_support_attachments_message on support_attachments (message_id);

-- Журнал действий сотрудников. Записи только добавляются: удаления и правки в приложении нет.
create table if not exists support_audit
(
    id          bigserial primary key,
    ticket_id   bigint references support_tickets (id),
    admin_id    bigint references admins (id),
    admin_email varchar(255),
    action      varchar(40) not null,
    details     varchar(1000),
    created_at  timestamp   not null default now()
);
create index if not exists idx_support_audit_ticket on support_audit (ticket_id, created_at desc);
create index if not exists idx_support_audit_created on support_audit (created_at desc);
