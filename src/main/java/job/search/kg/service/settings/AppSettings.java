package job.search.kg.service.settings;

import job.search.kg.entity.Admin;
import job.search.kg.entity.AppSetting;
import job.search.kg.repo.AppSettingRepository;
import job.search.kg.service.staff.AuditService;
import job.search.kg.service.staff.StaffAccess;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Настройки платформы (ТЗ, п. 14 «Настройки»; менять может только администратор — п. 9).
 * Значение по умолчанию берётся из application.yml / переменных окружения; изменённое хранится в app_settings
 * и действует сразу, без деплоя. Кэш обновляется при сохранении и раз в минуту (на случай нескольких серверов).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AppSettings {

    public enum Type { INT, BOOL, TEXT }

    /** Описание настройки для экрана «Настройки» */
    public record Def(String key, String group, String title, String hint, Type type, Integer min, Integer max, String fallback) {
    }

    public record Item(String key, String group, String title, String hint, Type type, Integer min, Integer max,
                       String value, String defaultValue, boolean changed, LocalDateTime updatedAt) {
    }

    /** Бесплатный режим: контакты и сериалы открыты всем, тарифы PRO скрыты и не продаются */
    public static final String FREE_MODE = "pro.free-mode";

    /** Ключ → (настройка yml, значение по умолчанию). Порядок — порядок на экране. */
    public static final List<Def> DEFS = List.of(
            new Def(FREE_MODE, "Тарифы", "Бесплатный режим",
                    "Да — всё открыто всем, PRO и цены скрыты, оплата отключена. Нет — тарифы PRO снова работают", Type.BOOL, null, null, "true"),
            new Def("support.telegram-username", "Техподдержка", "Ник поддержки в Telegram",
                    "Без @. Кнопка «Написать в поддержку» в боте и запасной контакт в приложении", Type.TEXT, null, null, ""),
            new Def("support.work-hours.start", "Техподдержка", "Начало рабочего дня, час", "Для подсчёта времени ответа", Type.INT, 0, 23, "9"),
            new Def("support.work-hours.end", "Техподдержка", "Конец рабочего дня, час", null, Type.INT, 1, 24, "21"),
            new Def("support.sla.first-response-minutes", "Техподдержка", "Первый ответ, минут", "Цель по ТЗ — 30 минут", Type.INT, 5, 1440, "30"),
            new Def("support.sla.resolve-hours", "Техподдержка", "Решить обращение, часов", null, Type.INT, 1, 720, "24"),
            new Def("ops.vacancy-days", "Публикации", "Срок публикации вакансии оператора, дней",
                    "Потом статус «Срок истёк», можно продлить", Type.INT, 1, 180, "30"),
            new Def("moderation.auto-scan", "Модерация", "Автопроверка объявлений",
                    "Каждые 30 минут: подозрительные слова, ссылки, нереальная оплата, дубли", Type.BOOL, null, null, "true"),
            new Def("moderation.high-priority-complaints", "Модерация", "Жалоб до пометки «важно»", null, Type.INT, 1, 50, "3"),
            new Def("moderation.daily-complaints-limit", "Модерация", "Жалоб от одного человека в сутки", "Защита от спама жалобами", Type.INT, 1, 100, "10"),
            new Def("bonus.referral.hold-days", "Бонусы и выводы", "Удержание реферальных баллов, дней",
                    "Свежие реферальные баллы нельзя вывести (защита от возвратов)", Type.INT, 0, 60, "14"),
            new Def("bonus.withdraw.review-amount-som", "Бонусы и выводы", "Проверка вывода от суммы, сом",
                    "Выводы от этой суммы ждут одобрения администратора", Type.INT, 100, 100000, "500"),
            new Def("bonus.withdraw.new-account-days", "Бонусы и выводы", "«Новый аккаунт», дней", "Выводы новых аккаунтов — на проверку", Type.INT, 0, 90, "7"),
            new Def("bonus.withdraw.max-per-day", "Бонусы и выводы", "Выводов в сутки без проверки", null, Type.INT, 1, 20, "2"),
            new Def("bonus.withdraw.referral-burst", "Бонусы и выводы", "Подозрительно много реферальных оплат за сутки", null, Type.INT, 2, 100, "5"));

    private static final Map<String, Def> BY_KEY = new LinkedHashMap<>();

    static {
        DEFS.forEach(d -> BY_KEY.put(d.key(), d));
    }

    private final AppSettingRepository repository;
    private final AuditService audit;
    private final Environment env;
    private final Map<String, String> cache = new ConcurrentHashMap<>();
    private volatile long loadedAt;

    public int getInt(String key) {
        String v = get(key);
        try {
            return Integer.parseInt(v.trim());
        } catch (Exception e) {
            return Integer.parseInt(defaultValue(BY_KEY.get(key)));
        }
    }

    public boolean getBool(String key) {
        return Boolean.parseBoolean(get(key).trim());
    }

    public String getText(String key) {
        return get(key);
    }

    private String get(String key) {
        Def d = BY_KEY.get(key);
        if (d == null) throw new IllegalArgumentException("Неизвестная настройка " + key);
        refreshIfStale();
        String v = cache.get(key);
        return v != null ? v : defaultValue(d);
    }

    /** Значение из конфигурации (yml / переменные окружения), иначе — из описания */
    private String defaultValue(Def d) {
        return env.getProperty(d.key(), d.fallback());
    }

    private void refreshIfStale() {
        if (System.currentTimeMillis() - loadedAt < 60_000) return;
        try {
            Map<String, String> fresh = new HashMap<>();
            repository.findAll().forEach(s -> fresh.put(s.getKey(), s.getValue()));
            cache.keySet().retainAll(fresh.keySet());
            cache.putAll(fresh);
        } catch (Exception e) {
            log.warn("Settings not loaded, using defaults: {}", e.getMessage());
        }
        loadedAt = System.currentTimeMillis();
    }

    @Transactional(readOnly = true)
    public List<Item> list() {
        Map<String, AppSetting> saved = new HashMap<>();
        repository.findAll().forEach(s -> saved.put(s.getKey(), s));
        return DEFS.stream().map(d -> {
            AppSetting s = saved.get(d.key());
            String def = defaultValue(d);
            return new Item(d.key(), d.group(), d.title(), d.hint(), d.type(), d.min(), d.max(),
                    s != null ? s.getValue() : def, def, s != null, s != null ? s.getUpdatedAt() : null);
        }).toList();
    }

    /** Сохранить изменённые значения. null или "" — вернуть значение по умолчанию. */
    @Transactional
    public List<Item> update(Map<String, String> values, Admin by) {
        StaffAccess.requireAdmin(by);
        if (values == null || values.isEmpty()) return list();
        Map<String, Object> before = new LinkedHashMap<>(), after = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : values.entrySet()) {
            Def d = BY_KEY.get(e.getKey());
            if (d == null) throw new IllegalArgumentException("Неизвестная настройка " + e.getKey());
            String old = get(d.key());
            String value = e.getValue() == null ? null : e.getValue().trim();
            if (value == null || value.isEmpty() && d.type() != Type.TEXT) {
                repository.deleteById(d.key());
                cache.remove(d.key());
                value = defaultValue(d);
            } else {
                value = validate(d, value);
                AppSetting s = repository.findById(d.key()).orElseGet(AppSetting::new);
                s.setKey(d.key());
                s.setValue(value);
                s.setUpdatedBy(by.getId());
                s.setUpdatedAt(LocalDateTime.now());
                repository.save(s);
                cache.put(d.key(), value);
            }
            if (!Objects.equals(old, value)) {
                before.put(d.title(), old);
                after.put(d.title(), value);
            }
        }
        String changes = AuditService.diff(before, after);
        if (changes != null) audit.log(by, "SETTINGS_UPDATE", "SETTINGS", null, "Изменены настройки: " + String.join(", ", after.keySet()), changes);
        return list();
    }

    private static String validate(Def d, String value) {
        switch (d.type()) {
            case INT -> {
                int n;
                try {
                    n = Integer.parseInt(value);
                } catch (NumberFormatException e) {
                    throw new IllegalArgumentException("«" + d.title() + "» — нужно число");
                }
                if ((d.min() != null && n < d.min()) || (d.max() != null && n > d.max())) {
                    throw new IllegalArgumentException("«" + d.title() + "» — от " + d.min() + " до " + d.max());
                }
                return String.valueOf(n);
            }
            case BOOL -> {
                if (!value.equalsIgnoreCase("true") && !value.equalsIgnoreCase("false")) throw new IllegalArgumentException("«" + d.title() + "» — да или нет");
                return value.toLowerCase(Locale.ROOT);
            }
            default -> {
                String v = value.replaceFirst("^@", "");
                if (v.length() > 200) throw new IllegalArgumentException("«" + d.title() + "» — слишком длинно");
                if (d.key().equals("support.telegram-username") && !v.isEmpty() && !v.matches("[A-Za-z0-9_]{3,64}|\\+?\\d{9,15}")) {
                    throw new IllegalArgumentException("Ник Telegram — латиница, цифры и _ (или номер телефона)");
                }
                return v;
            }
        }
    }
}
