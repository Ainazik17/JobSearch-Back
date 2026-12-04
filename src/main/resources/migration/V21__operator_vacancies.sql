-- Этап 3: вакансии от имени работодателя — жизненный цикл, поля из ТЗ (п. 5), срок публикации и продление.

alter table vacancies add column if not exists moderation_status varchar(20) not null default 'PUBLISHED';
update vacancies set moderation_status = case
    when is_active then 'PUBLISHED'
    when closed_at is not null then 'ARCHIVED'
    else 'PAUSED' end;
alter table vacancies drop constraint if exists vacancies_moderation_status_check;
alter table vacancies add constraint vacancies_moderation_status_check check (moderation_status in
    ('DRAFT', 'PENDING_REVIEW', 'PUBLISHED', 'PAUSED', 'EXPIRED', 'ARCHIVED', 'REJECTED'));
alter table vacancies add column if not exists moderation_comment varchar(500);
alter table vacancies add column if not exists district varchar(255);
alter table vacancies add column if not exists headcount integer;
alter table vacancies add column if not exists salary_from integer;
alter table vacancies add column if not exists salary_to integer;
alter table vacancies add column if not exists requirements text;
alter table vacancies add column if not exists duties text;
alter table vacancies add column if not exists additional_info text;
alter table vacancies add column if not exists created_by_admin_id bigint references admins (id);
alter table vacancies add column if not exists consent_method varchar(20);
alter table vacancies add column if not exists consent_confirmed_at timestamp;
-- Срок публикации: у вакансий, созданных операторами, 30 дней с продлением. У прежних — без срока (null).
alter table vacancies add column if not exists published_at timestamp;
alter table vacancies add column if not exists expires_at timestamp;
create index if not exists idx_vacancies_moderation on vacancies (moderation_status, created_at desc);
create index if not exists idx_vacancies_expires on vacancies (expires_at) where moderation_status = 'PUBLISHED';
