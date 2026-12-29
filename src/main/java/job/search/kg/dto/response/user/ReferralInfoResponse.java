package job.search.kg.dto.response.user;

import job.search.kg.entity.Subscription;
import lombok.Data;

import java.util.List;

@Data
public class ReferralInfoResponse {
    private String referralCode;
    private String referralLink;
    private Integer referralsCount;
    /** Приглашённые, которые хотя бы раз оплатили PRO */
    private Integer payingReferralsCount;
    /** Подарочные баллы пригласившему за каждого нового пользователя */
    private Integer rewardPerReferral;
    /** Сколько баллов стоит поднятие в топ на 24 часа */
    private Integer boostCost;
    /** Процент с каждой оплаты PRO приглашённым */
    private Integer rewardPercent;
    /** Сколько месяцев с первой покупки друга платятся 10% */
    private Integer rewardMonths;
    /** Заработано выводимых баллов (10% с оплат и старые +100), без подарочных за регистрацию */
    private Integer earnedPoints;
    /** Сколько баллов принесёт оплата каждого тарифа другом */
    private List<Example> examples;

    public record Example(Subscription.PlanType planType, String planTitle, int price, int points) {
    }
}
