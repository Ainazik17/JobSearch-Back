package job.search.kg.dto.request.admin;

import job.search.kg.entity.Subscription;
import lombok.Data;

@Data
public class ProGrantRequest {
    private Long telegramId;
    private String username;
    private Subscription.PlanType planType;
    /** Необязательно: своё число дней вместо срока тарифа */
    private Integer days;
    private String reason;
}
