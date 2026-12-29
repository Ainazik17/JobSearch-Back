-- Логотип вакансии, у автора которой нет профиля компании
alter table vacancies add column if not exists company_logo_url varchar(500);
