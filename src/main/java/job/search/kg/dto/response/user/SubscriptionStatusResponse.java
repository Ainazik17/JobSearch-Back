package job.search.kg.dto.response.user;

import job.search.kg.entity.Subscription;
import lombok.Data;

import java.time.LocalDateTime;

@Data
public class SubscriptionStatusResponse {
    private Boolean hasActiveSubscription;
    /** Бесплатный режим: всё открыто всем, PRO и цены в приложении скрыты */
    private Boolean freeMode;
    /** FREE или PRO */
    private String status;
    private Subscription.PlanType planType;
    private String planTitle;
    private Subscription.Source source;
    private LocalDateTime startDate;
    private LocalDateTime endDate;
    private Long daysLeft;
    private Long hoursLeft;
}
