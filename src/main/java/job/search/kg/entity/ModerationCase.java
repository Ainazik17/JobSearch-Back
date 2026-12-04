package job.search.kg.entity;

import jakarta.persistence.*;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDateTime;

/** Случай модерации (ТЗ, п. 11): жалобы на объект, подозрение по правилам или дубль. Решения — в журнале действий. */
@Entity
@Table(name = "moderation_cases")
@Data
@NoArgsConstructor
public class ModerationCase {

    public enum Kind { COMPLAINT, SUSPICIOUS, DUPLICATE }

    public enum TargetType { VACANCY, RESUME, GIG, SERVICE, COMPANY, USER }

    public enum Status { OPEN, ESCALATED, RESOLVED, DISMISSED }

    public enum Priority { NORMAL, HIGH }

    /** APPROVE — нарушений нет / одобрить публикацию, FIX — на исправление, REJECT — отклонить (в архив),
     *  BLOCK — заблокировать (на срок или бессрочно), DISMISS — жалоба / подозрение необоснованны */
    public enum Decision { APPROVE, FIX, REJECT, BLOCK, DISMISS }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Kind kind;

    @Enumerated(EnumType.STRING)
    @Column(name = "target_type", nullable = false, length = 20)
    private TargetType targetType;

    @Column(name = "target_id", nullable = false)
    private Long targetId;

    /** Код причины: FRAUD_WORDS, EXTERNAL_LINKS, SALARY_ANOMALY, BURST, SAME_TITLE… или COMPLAINTS */
    @Column(nullable = false, length = 40)
    private String reason;

    @Column(columnDefinition = "TEXT")
    private String details;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Status status = Status.OPEN;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private Priority priority = Priority.NORMAL;

    @Column(name = "complaints_count", nullable = false)
    private Integer complaintsCount = 0;

    @Column(name = "escalated_by")
    private Long escalatedBy;

    @Column(name = "escalated_at")
    private LocalDateTime escalatedAt;

    @Column(name = "escalate_comment", length = 1000)
    private String escalateComment;

    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private Decision decision;

    @Column(name = "decision_comment", length = 1000)
    private String decisionComment;

    @Column(name = "block_until")
    private LocalDateTime blockUntil;

    @Column(name = "block_lifted_at")
    private LocalDateTime blockLiftedAt;

    @Column(name = "author_banned", nullable = false)
    private Boolean authorBanned = false;

    @Column(name = "resolved_by")
    private Long resolvedBy;

    @Column(name = "resolved_at")
    private LocalDateTime resolvedAt;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    public boolean isOpen() {
        return status == Status.OPEN || status == Status.ESCALATED;
    }
}
