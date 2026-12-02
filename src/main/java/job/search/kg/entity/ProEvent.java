package job.search.kg.entity;

import jakarta.persistence.*;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDateTime;

/** Событие воронки страницы PRO: просмотр или выбор тарифа. */
@Entity
@Table(name = "pro_events")
@Data
@NoArgsConstructor
public class ProEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id")
    private Long userId;

    @Enumerated(EnumType.STRING)
    @Column(name = "event", nullable = false, length = 30)
    private Type event;

    @Enumerated(EnumType.STRING)
    @Column(name = "plan_type", length = 30)
    private Subscription.PlanType planType;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    public enum Type {
        PAGE_VIEW,
        PLAN_SELECT
    }
}
