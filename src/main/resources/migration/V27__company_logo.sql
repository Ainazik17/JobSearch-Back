-- Логотип компании: квадрат рядом с названием (обложка — отдельно, cover_url)
alter table companies add column if not exists logo_url varchar(500);
