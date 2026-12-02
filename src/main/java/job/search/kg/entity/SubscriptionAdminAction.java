package job.search.kg.entity;

import jakarta.persistence.*;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDateTime;

/** Журнал ручных выдач и отключений PRO администраторами. */
@Entity
@Table(name = "subscription_admin_actions")
@Data
@NoArgsConstructor
public class SubscriptionAdminAction {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "admin_id")
    private Long adminId;

    @Column(name = "admin_email")
    private String adminEmail;

    @Column(name = "user_id")
    private Long userId;

    @Column(name = "subscription_id")
    private Long subscriptionId;

    @Enumerated(EnumType.STRING)
    @Column(name = "action", nullable = false, length = 20)
    private Action action;

    @Enumerated(EnumType.STRING)
    @Column(name = "plan_type", length = 30)
    private Subscription.PlanType planType;

    @Column(name = "days")
    private Integer days;

    @Column(name = "end_date_before")
    private LocalDateTime endDateBefore;

    @Column(name = "end_date_after")
    private LocalDateTime endDateAfter;

    @Column(name = "reason", length = 500)
    private String reason;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    public enum Action {
        GRANT,
        DEACTIVATE
    }
}
