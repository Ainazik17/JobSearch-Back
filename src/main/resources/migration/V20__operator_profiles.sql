-- Этап 2: соискатели и работодатели, созданные операторами; предварительные пользователи; статусы и модерация.

-- Предварительный пользователь (анкету создал оператор до регистрации человека)
alter table users add column if not exists created_by_admin_id bigint references admins (id);
alter table users add column if not exists merged_into_user_id bigint references users (id);
create index if not exists idx_users_phone on users (phone);

-- Анкеты соискателей: жизненный цикл и поля из ТЗ (п. 3)
alter table resumes add column if not exists moderation_status varchar(20) not null default 'PUBLISHED';
update resumes set moderation_status = case when is_active then 'PUBLISHED' else 'PAUSED' end;
alter table resumes drop constraint if exists resumes_moderation_status_check;
alter table resumes add constraint resumes_moderation_status_check check (moderation_status in
    ('DRAFT', 'PENDING_REVIEW', 'PUBLISHED', 'PAUSED', 'ARCHIVED', 'REJECTED'));
alter table resumes add column if not exists moderation_comment varchar(500);
alter table resumes add column if not exists education varchar(255);
alter table resumes add column if not exists desired_salary varchar(100);
alter table resumes add column if not exists work_schedule varchar(255);
alter table resumes add column if not exists created_by_admin_id bigint references admins (id);
alter table resumes add column if not exists consent_method varchar(20);
alter table resumes add column if not exists consent_confirmed_at timestamp;
create index if not exists idx_resumes_moderation on resumes (moderation_status, created_at desc);

-- Работодатели (п. 4)
alter table companies add column if not exists status varchar(20) not null default 'ACTIVE';
alter table companies drop constraint if exists companies_status_check;
alter table companies add constraint companies_status_check check (status in
    ('ACTIVE', 'PENDING_REVIEW', 'BLOCKED', 'ARCHIVED'));
alter table companies add column if not exists status_comment varchar(500);
alter table companies add column if not exists contact_name varchar(255);
alter table companies add column if not exists contact_phone varchar(20);
alter table companies add column if not exists address varchar(500);
alter table companies add column if not exists created_by_admin_id bigint references admins (id);
alter table companies add column if not exists consent_method varchar(20);
alter table companies add column if not exists consent_confirmed_at timestamp;
create index if not exists idx_companies_status on companies (status);
