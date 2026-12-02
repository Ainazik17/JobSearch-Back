package job.search.kg.service.pro;

import job.search.kg.entity.Subscription.PlanType;
import job.search.kg.entity.User;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/**
 * Тарифы WORK KG PRO — единственное место с ценами, сроками и бонусами.
 * Продаются за деньги только 1, 3 и 6 месяцев; THREE_DAYS / ONE_WEEK — старые подписки и покупка за баллы.
 */
public final class ProPlans {

    /** Курс баллов проекта: 10 баллов = 1 сом (100 баллов = 10 сом). Единый для всего проекта. */
    public static final int POINTS_PER_SOM = 10;
    /** Пригласившему — 10% от каждой оплаты PRO другом */
    public static final BigDecimal REFERRAL_SHARE = new BigDecimal("0.10");
    public static final String CURRENCY = "KGS";

    public record Plan(PlanType type, int price, int days, int bonusPoints, String badge) {
    }

    private static final List<Plan> FOR_SALE = List.of(
            new Plan(PlanType.ONE_MONTH, 599, 30, 500, null),
            new Plan(PlanType.THREE_MONTHS, 990, 90, 1500, "Популярный"),
            new Plan(PlanType.SIX_MONTHS, 1790, 180, 3000, "Максимальная выгода")
    );

    private ProPlans() {
    }

    public static List<Plan> forSale() {
        return FOR_SALE;
    }

    public static Plan forSale(PlanType type) {
        return FOR_SALE.stream().filter(p -> p.type() == type).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Тариф недоступен для покупки: " + type));
    }

    public static boolean isForSale(PlanType type) {
        return FOR_SALE.stream().anyMatch(p -> p.type() == type);
    }

    public static int days(PlanType type) {
        return switch (type) {
            case THREE_DAYS -> 3;
            case ONE_WEEK -> 7;
            case ONE_MONTH -> 30;
            case THREE_MONTHS -> 90;
            case SIX_MONTHS -> 180;
        };
    }

    /** Бонус за покупку за деньги; у снятых с продажи тарифов — 0 */
    public static int bonusPoints(PlanType type) {
        return isForSale(type) ? forSale(type).bonusPoints() : 0;
    }

    /** 10% от оплаченной суммы в баллах, вниз до целого: 599 сом → 59,9 сом → 599 баллов */
    public static int referralPoints(BigDecimal paidSom) {
        if (paidSom == null || paidSom.signum() <= 0) return 0;
        return paidSom.multiply(REFERRAL_SHARE)
                .multiply(BigDecimal.valueOf(POINTS_PER_SOM))
                .setScale(0, RoundingMode.DOWN)
                .intValue();
    }

    public static String title(PlanType type) {
        return title(type, User.Language.RU);
    }

    public static String title(PlanType type, User.Language lang) {
        User.Language l = lang == null ? User.Language.RU : lang;
        return switch (l) {
            case RU -> switch (type) {
                case THREE_DAYS -> "3 дня";
                case ONE_WEEK -> "1 неделя";
                case ONE_MONTH -> "1 месяц";
                case THREE_MONTHS -> "3 месяца";
                case SIX_MONTHS -> "6 месяцев";
            };
            case KY -> switch (type) {
                case THREE_DAYS -> "3 күн";
                case ONE_WEEK -> "1 апта";
                case ONE_MONTH -> "1 ай";
                case THREE_MONTHS -> "3 ай";
                case SIX_MONTHS -> "6 ай";
            };
            case EN -> switch (type) {
                case THREE_DAYS -> "3 days";
                case ONE_WEEK -> "1 week";
                case ONE_MONTH -> "1 month";
                case THREE_MONTHS -> "3 months";
                case SIX_MONTHS -> "6 months";
            };
        };
    }
}
