package job.search.kg.dto.response.pro;

import job.search.kg.entity.Subscription;

/** Карточка тарифа на странице PRO */
public record ProPlanResponse(
        Subscription.PlanType planType,
        String title,
        int price,
        String currency,
        int days,
        int bonusPoints,
        /** Сколько сом стоят бонусные баллы по курсу проекта */
        int bonusSom,
        int pricePerMonth,
        /** Экономия относительно помесячной оплаты, % */
        int savingsPercent,
        String badge
) {
}
