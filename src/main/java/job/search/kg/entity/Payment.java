package job.search.kg.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Entity
@Table(name = "payments")
@Data
@NoArgsConstructor
@AllArgsConstructor
public class Payment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id")
    private User user;

    @Column(name = "payment_id", unique = true, nullable = false)
    private String paymentId; // ID от Финика

    @Column(name = "amount", nullable = false, precision = 10, scale = 2)
    private BigDecimal amount;

    @Column(unique = true)
    private String transactionId;

    private String receiptNumber;

    @Enumerated(EnumType.STRING)
    @Column(name = "plan_type")
    private Subscription.PlanType planType;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private PaymentStatus status = PaymentStatus.PENDING;

    @Column(name = "payment_url", columnDefinition = "TEXT")
    private String paymentUrl;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "completed_at")
    private LocalDateTime completedAt;

    @Column(name = "currency", length = 3, nullable = false)
    private String currency = "KGS";

    /** true — оплачено при действующей подписке (продление) */
    @Column(name = "is_renewal")
    private Boolean isRenewal;

    @Column(name = "bonus_points")
    private Integer bonusPoints;

    /** Сколько баллов получил пригласивший с этого платежа */
    @Column(name = "referral_points")
    private Integer referralPoints;

    @Column(name = "subscription_id")
    private Long subscriptionId;

    /** Дата окончания PRO сразу после этого платежа */
    @Column(name = "subscription_end_date")
    private LocalDateTime subscriptionEndDate;

    @Column(name = "failure_reason")
    private String failureReason;

    @Column(name = "refunded_at")
    private LocalDateTime refundedAt;

    @Column(name = "refund_reason", length = 500)
    private String refundReason;

    @Column(name = "refunded_by")
    private String refundedBy;

    /** Баллы, которые не удалось списать при возврате (уже потрачены или выведены) */
    @Column(name = "clawback_shortfall")
    private Integer clawbackShortfall;

    public enum PaymentStatus {
        PENDING,
        SUCCESS,
        FAILED,
        EXPIRED,
        CANCELED,
        REFUNDED   // деньги возвращены, бонусы и реферальные баллы списаны, срок PRO уменьшен
    }
}