-- Сферы «Автосервис» и «Дети, медицина, образование»: раньше эти профессии попадали в «Другое»

insert into spheres(name_ru, name_ky, name_en, is_active, created_at)
select 'Автосервис', 'Автосервис', 'Car Service', true, now()
where not exists (select 1 from spheres where name_ru = 'Автосервис');

insert into categories(sphere_id, name_ru, name_ky, name_en, is_active, created_at)
select s.id, 'Ремонт авто', 'Авто оңдоо', 'Car Repair', true, now() from spheres s
where s.name_ru = 'Автосервис' and not exists (select 1 from categories c where c.sphere_id = s.id and c.name_ru = 'Ремонт авто');
insert into subcategories(category_id, name_ru, name_ky, name_en, is_active, created_at)
select c.id, v.ru, v.ky, v.en, true, now()
from categories c join spheres s on s.id = c.sphere_id, (values
    (1, 'Автомеханик', 'Автомеханик', 'Car Mechanic'),
    (2, 'Моторист', 'Моторист', 'Engine Mechanic'),
    (3, 'Автоэлектрик', 'Автоэлектрик', 'Auto Electrician'),
    (4, 'Ходовщик', 'Жүрүүчү бөлүк устасы', 'Suspension Mechanic'),
    (5, 'Шиномонтажник', 'Шиномонтажчы', 'Tire Fitter'),
    (6, 'Кузовщик-маляр', 'Кузов устасы', 'Body Repair and Paint'),
    (7, 'Другое', 'Башка', 'Other')) v(ord, ru, ky, en)
where s.name_ru = 'Автосервис' and c.name_ru = 'Ремонт авто'
  and not exists (select 1 from subcategories x where x.category_id = c.id and x.name_ru = v.ru)
order by v.ord;

insert into categories(sphere_id, name_ru, name_ky, name_en, is_active, created_at)
select s.id, 'Мойка и детейлинг', 'Жуу жана детейлинг', 'Car Wash and Detailing', true, now() from spheres s
where s.name_ru = 'Автосервис' and not exists (select 1 from categories c where c.sphere_id = s.id and c.name_ru = 'Мойка и детейлинг');
insert into subcategories(category_id, name_ru, name_ky, name_en, is_active, created_at)
select c.id, v.ru, v.ky, v.en, true, now()
from categories c join spheres s on s.id = c.sphere_id, (values
    (1, 'Автомойщик', 'Авто жуучу', 'Car Washer'),
    (2, 'Детейлер', 'Детейлер', 'Detailer'),
    (3, 'Тонировщик', 'Тонировка устасы', 'Window Tinter'),
    (4, 'Другое', 'Башка', 'Other')) v(ord, ru, ky, en)
where s.name_ru = 'Автосервис' and c.name_ru = 'Мойка и детейлинг'
  and not exists (select 1 from subcategories x where x.category_id = c.id and x.name_ru = v.ru)
order by v.ord;

insert into categories(sphere_id, name_ru, name_ky, name_en, is_active, created_at)
select s.id, 'Другое', 'Башка', 'Other', true, now() from spheres s
where s.name_ru = 'Автосервис' and not exists (select 1 from categories c where c.sphere_id = s.id and c.name_ru = 'Другое');
insert into subcategories(category_id, name_ru, name_ky, name_en, is_active, created_at)
select c.id, v.ru, v.ky, v.en, true, now()
from categories c join spheres s on s.id = c.sphere_id, (values
    (1, 'Другое', 'Башка', 'Other')) v(ord, ru, ky, en)
where s.name_ru = 'Автосервис' and c.name_ru = 'Другое'
  and not exists (select 1 from subcategories x where x.category_id = c.id and x.name_ru = v.ru)
order by v.ord;

insert into spheres(name_ru, name_ky, name_en, is_active, created_at)
select 'Дети, медицина, образование', 'Балдар, медицина, билим берүү', 'Childcare, Medicine and Education', true, now()
where not exists (select 1 from spheres where name_ru = 'Дети, медицина, образование');

insert into categories(sphere_id, name_ru, name_ky, name_en, is_active, created_at)
select s.id, 'Дети и дом', 'Балдар жана үй', 'Childcare and Home', true, now() from spheres s
where s.name_ru = 'Дети, медицина, образование' and not exists (select 1 from categories c where c.sphere_id = s.id and c.name_ru = 'Дети и дом');
insert into subcategories(category_id, name_ru, name_ky, name_en, is_active, created_at)
select c.id, v.ru, v.ky, v.en, true, now()
from categories c join spheres s on s.id = c.sphere_id, (values
    (1, 'Няня', 'Бала багуучу', 'Nanny'),
    (2, 'Воспитатель', 'Тарбиячы', 'Kindergarten Teacher'),
    (3, 'Помощник воспитателя', 'Тарбиячынын жардамчысы', 'Teacher Assistant'),
    (4, 'Домработница', 'Үй кызматкери', 'Housekeeper'),
    (5, 'Другое', 'Башка', 'Other')) v(ord, ru, ky, en)
where s.name_ru = 'Дети, медицина, образование' and c.name_ru = 'Дети и дом'
  and not exists (select 1 from subcategories x where x.category_id = c.id and x.name_ru = v.ru)
order by v.ord;

insert into categories(sphere_id, name_ru, name_ky, name_en, is_active, created_at)
select s.id, 'Медицина', 'Медицина', 'Medicine', true, now() from spheres s
where s.name_ru = 'Дети, медицина, образование' and not exists (select 1 from categories c where c.sphere_id = s.id and c.name_ru = 'Медицина');
insert into subcategories(category_id, name_ru, name_ky, name_en, is_active, created_at)
select c.id, v.ru, v.ky, v.en, true, now()
from categories c join spheres s on s.id = c.sphere_id, (values
    (1, 'Врач', 'Дарыгер', 'Doctor'),
    (2, 'Медсестра', 'Медайым', 'Nurse'),
    (3, 'Медицинский регистратор', 'Медициналык каттоочу', 'Medical Receptionist'),
    (4, 'Фармацевт', 'Фармацевт', 'Pharmacist'),
    (5, 'Ветеринар', 'Ветеринар', 'Veterinarian'),
    (6, 'Другое', 'Башка', 'Other')) v(ord, ru, ky, en)
where s.name_ru = 'Дети, медицина, образование' and c.name_ru = 'Медицина'
  and not exists (select 1 from subcategories x where x.category_id = c.id and x.name_ru = v.ru)
order by v.ord;

insert into categories(sphere_id, name_ru, name_ky, name_en, is_active, created_at)
select s.id, 'Образование', 'Билим берүү', 'Education', true, now() from spheres s
where s.name_ru = 'Дети, медицина, образование' and not exists (select 1 from categories c where c.sphere_id = s.id and c.name_ru = 'Образование');
insert into subcategories(category_id, name_ru, name_ky, name_en, is_active, created_at)
select c.id, v.ru, v.ky, v.en, true, now()
from categories c join spheres s on s.id = c.sphere_id, (values
    (1, 'Учитель', 'Мугалим', 'School Teacher'),
    (2, 'Репетитор', 'Репетитор', 'Tutor'),
    (3, 'Преподаватель курсов', 'Курс окутуучусу', 'Course Instructor'),
    (4, 'Другое', 'Башка', 'Other')) v(ord, ru, ky, en)
where s.name_ru = 'Дети, медицина, образование' and c.name_ru = 'Образование'
  and not exists (select 1 from subcategories x where x.category_id = c.id and x.name_ru = v.ru)
order by v.ord;

insert into categories(sphere_id, name_ru, name_ky, name_en, is_active, created_at)
select s.id, 'Другое', 'Башка', 'Other', true, now() from spheres s
where s.name_ru = 'Дети, медицина, образование' and not exists (select 1 from categories c where c.sphere_id = s.id and c.name_ru = 'Другое');
insert into subcategories(category_id, name_ru, name_ky, name_en, is_active, created_at)
select c.id, v.ru, v.ky, v.en, true, now()
from categories c join spheres s on s.id = c.sphere_id, (values
    (1, 'Другое', 'Башка', 'Other')) v(ord, ru, ky, en)
where s.name_ru = 'Дети, медицина, образование' and c.name_ru = 'Другое'
  and not exists (select 1 from subcategories x where x.category_id = c.id and x.name_ru = v.ru)
order by v.ord;
