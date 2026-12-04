package job.search.kg.service.moderation;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Правила авто-проверки объявлений (ТЗ, п. 11: подозрительные вакансии, недостоверные задания, мошеннические услуги,
 * дубли). Срабатывание — не решение, а повод модератору посмотреть.
 */
public final class ModerationRules {

    private ModerationRules() {
    }

    public static final String FRAUD_WORDS = "FRAUD_WORDS";
    public static final String EXTERNAL_LINKS = "EXTERNAL_LINKS";
    public static final String SALARY_ANOMALY = "SALARY_ANOMALY";
    public static final String BURST = "BURST";
    public static final String SAME_TITLE = "SAME_TITLE";
    public static final String SAME_PHONE = "SAME_PHONE";
    public static final String COMPLAINTS = "COMPLAINTS";

    public static final Map<String, String> REASON_TITLE = Map.of(
            COMPLAINTS, "Жалобы пользователей",
            FRAUD_WORDS, "Подозрительные слова",
            EXTERNAL_LINKS, "Ссылки на сторонние ресурсы",
            SALARY_ANOMALY, "Нереальная оплата",
            BURST, "Много объявлений за сутки",
            SAME_TITLE, "Повтор объявления",
            SAME_PHONE, "Тот же телефон у другого аккаунта");

    /** Признаки мошенничества и запрещённого: предоплата, «взнос», ставки, закладки, интим… */
    private static final List<Pattern> FRAUD = List.of(
            Pattern.compile("предоплат\\p{L}*"),
            Pattern.compile("вступительн\\p{L}*"),
            Pattern.compile("взнос\\p{L}*"),
            Pattern.compile("залог\\p{L}*"),
            Pattern.compile("оплат\\p{L}*\\s+(за\\s+)?(обучени|форм|оформлени|регистрац|пропуск|медкнижк)\\p{L}*"),
            Pattern.compile("инвестиц\\p{L}*"),
            Pattern.compile("крипт\\p{L}*"),
            Pattern.compile("казино"),
            Pattern.compile("букмекер\\p{L}*"),
            Pattern.compile("ставк\\p{L}*\\s+на\\s+спорт"),
            Pattern.compile("закладк\\p{L}*"),
            Pattern.compile("кладмен\\p{L}*"),
            Pattern.compile("интим\\p{L}*"),
            Pattern.compile("эскорт\\p{L}*"),
            Pattern.compile("без\\s+вложени\\p{L}*"),
            Pattern.compile("пассивн\\p{L}*\\s+доход\\p{L}*"),
            Pattern.compile("л[её]гк\\p{L}*\\s+(заработ|деньг)\\p{L}*"),
            Pattern.compile("работа\\s+в\\s+интернете\\s+от\\s+\\d"),
            Pattern.compile("сетев\\p{L}*\\s+маркетинг\\p{L}*"));

    private static final Pattern LINKS = Pattern.compile(
            "(https?://\\S+|t\\.me/\\S+|wa\\.me/\\S+|bit\\.ly/\\S+|instagram\\.com/\\S+|tiktok\\.com/\\S+)");

    /** Найденные подозрительные слова (пусто — чисто) */
    public static List<String> fraudWords(String text) {
        if (text == null || text.isBlank()) return List.of();
        String s = text.toLowerCase(Locale.ROOT).replace('ё', 'е');
        Set<String> found = new LinkedHashSet<>();
        for (Pattern p : FRAUD) {
            Matcher m = p.matcher(s);
            if (m.find()) found.add(m.group());
        }
        return List.copyOf(found);
    }

    public static List<String> links(String text) {
        if (text == null || text.isBlank()) return List.of();
        Matcher m = LINKS.matcher(text.toLowerCase(Locale.ROOT));
        Set<String> found = new LinkedHashSet<>();
        while (m.find() && found.size() < 5) found.add(m.group());
        return List.copyOf(found);
    }

    /** Зарплата вакансии: явно выше рынка (> 400 000 сом в месяц) */
    public static boolean vacancySalaryAnomaly(Integer from, Integer to, String salaryText) {
        long max = Math.max(from == null ? 0 : from, to == null ? 0 : to);
        if (salaryText != null) {
            Matcher m = Pattern.compile("\\d[\\d\\s]{4,}").matcher(salaryText);
            while (m.find()) {
                String digits = m.group().replaceAll("\\s", "");
                if (digits.length() <= 9) max = Math.max(max, Long.parseLong(digits));
            }
        }
        return max > 400_000;
    }

    /** Оплата разового задания: за весь заказ ≥ 50 000, за смену ≥ 20 000, за час ≥ 5 000 сом */
    public static boolean gigPayAnomaly(Integer pay, String unit) {
        if (pay == null) return false;
        return switch (unit == null ? "TOTAL" : unit) {
            case "HOUR" -> pay >= 5_000;
            case "SHIFT" -> pay >= 20_000;
            default -> pay >= 50_000;
        };
    }

    /** Название для поиска дублей: без регистра, знаков и лишних пробелов */
    public static String normalizeTitle(String title) {
        if (title == null) return "";
        return title.toLowerCase(Locale.ROOT).replace('ё', 'е').replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
    }

    public static String phoneKey(String phone) {
        if (phone == null) return null;
        String d = phone.replaceAll("\\D", "");
        return d.length() < 9 ? null : d.substring(d.length() - 9);
    }
}
