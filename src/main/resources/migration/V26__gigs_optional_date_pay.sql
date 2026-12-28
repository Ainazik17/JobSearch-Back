-- Разовые задания без точной даты («по договорённости») и без суммы («Договорная»)
alter table gigs alter column work_date drop not null;
alter table gigs alter column pay drop not null;
