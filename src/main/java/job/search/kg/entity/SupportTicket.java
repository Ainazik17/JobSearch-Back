package job.search.kg.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/** Обращение в техподдержку */
@Entity
@Table(name = "support_tickets")
@Getter
@Setter
@NoArgsConstructor
public class SupportTicket {

    public enum Category { REGISTRATION, VACANCY, JOB_SEARCH, PAYMENT, BONUS, WITHDRAWAL, ACCOUNT, OTHER }

    public enum Status { NEW, IN_PROGRESS, WAITING_USER, RESOLVED, REJECTED;
        public boolean isClosed() { return this == RESOLVED || this == REJECTED; }
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id")
    private User user;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private Category category;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Status status = Status.NEW;

    @Column(nullable = false, columnDefinition = "text")
    private String description;

    @Column(name = "user_name")
    private String userName;
    @Column(name = "user_phone", length = 50)
    private String userPhone;
    @Column(name = "user_username")
    private String userUsername;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "assigned_admin_id")
    private Admin assignedTo;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;
    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;
    @Column(name = "first_response_at")
    private LocalDateTime firstResponseAt;
    @Column(name = "resolved_at")
    private LocalDateTime resolvedAt;
    @Column(name = "last_user_message_at")
    private LocalDateTime lastUserMessageAt;
    @Column(name = "last_operator_message_at")
    private LocalDateTime lastOperatorMessageAt;

    @Column(name = "unread_for_user", nullable = false)
    private Boolean unreadForUser = false;
    @Column(name = "unread_for_operator", nullable = false)
    private Boolean unreadForOperator = true;

    @Column(name = "reopen_count", nullable = false)
    private Integer reopenCount = 0;

    private Integer rating;
    @Column(name = "rating_comment", length = 1000)
    private String ratingComment;
    @Column(name = "rated_at")
    private LocalDateTime ratedAt;
}
