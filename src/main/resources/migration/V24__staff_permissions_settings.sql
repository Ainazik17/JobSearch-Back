-- Этап 6 админки (ТЗ, п. 9, 13, 14): дополнительные права сотрудникам и настройки платформы.

-- Права сверх роли, которые выдаёт администратор («Управление правами»): finance.view, staff.stats, audit.all
alter table admins add column if not exists extra_permissions varchar(500);

-- Настройки, которые администратор меняет без деплоя. Нет строки — действует значение по умолчанию из конфигурации.
create table if not exists app_settings
(
    key        varchar(80)  primary key,
    value      varchar(500) not null,
    updated_by bigint references admins (id),
    updated_at timestamp(6) not null default now()
);
