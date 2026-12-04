package job.search.kg.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDateTime;
import java.util.List;

@Entity
@Table(name = "users")
@Data
@NoArgsConstructor
@AllArgsConstructor
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "telegram_id", unique = true, nullable = false)
    private Long telegramId;

    @Column(name = "username")
    private String username;

    @Column(name = "first_name")
    private String firstName;

    @Column(name = "last_name")
    private String lastName;

    @Column(name = "phone", length = 20)
    private String phone;

    @Enumerated(EnumType.STRING)
    @Column(name = "language", nullable = false)
    private Language language = Language.RU;

    /** Выводимые баллы (реферальные 10% и всё, что было до разделения кошельков). Можно вывести на карту. */
    /**
     * Предварительный пользователь: анкету / компанию создал оператор, человек ещё не заходил в бот.
     * telegram_id у него — заведомо несуществующий отрицательный (Telegram таких чатов не выдаёт),
     * сообщения ему не отправляются. Когда человек зайдёт в бот с тем же номером — всё переносится на его аккаунт.
     */
    public static final long PLACEHOLDER_TELEGRAM_BASE = -8_000_000_000_000_000_000L;

    public static boolean isPlaceholderTelegramId(Long telegramId) {
        return telegramId != null && telegramId <= -7_000_000_000_000_000_000L;
    }

    public boolean isPlaceholder() {
        return isPlaceholderTelegramId(telegramId);
    }

    @Column(name = "created_by_admin_id")
    private Long createdByAdminId;

    /** Предварительный пользователь, уже перенесённый на настоящий аккаунт */
    @Column(name = "merged_into_user_id")
    private Long mergedIntoUserId;

    @Column(name = "balance", nullable = false)
    private Integer balance = 0;

    /** Подарочные баллы WORK KG (бонус за PRO, регистрация, задания). Только внутри платформы, вывести нельзя. */
    @Column(name = "gift_balance", nullable = false)
    private Integer giftBalance = 0;

    /** Администратор запретил реферальные начисления (накрутки, мультиаккаунты) */
    @Column(name = "referral_blocked", nullable = false)
    private Boolean referralBlocked = false;

    @Column(name = "referral_blocked_reason", length = 500)
    private String referralBlockedReason;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "referrer_id")
    @JsonIgnore
    private User referrer;

    @Column(name = "referral_code", unique = true, length = 50)
    private String referralCode;

    @Column(name = "is_banned", nullable = false)
    private Boolean isBanned = false;

    /** Временная блокировка модератором: снимается автоматически */
    @Column(name = "banned_until")
    private java.time.LocalDateTime bannedUntil;

    @Column(name = "ban_reason", length = 500)
    private String banReason;

    // Настройки уведомлений (Профиль → Уведомления)
    @Column(name = "notify_vacancies", nullable = false)
    private Boolean notifyVacancies = true;

    @Column(name = "notify_resumes", nullable = false)
    private Boolean notifyResumes = true;

    @Column(name = "notify_gigs", nullable = false)
    private Boolean notifyGigs = true;

    @Column(name = "notify_companies", nullable = false)
    private Boolean notifyCompanies = true;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @JsonIgnore
    @OneToMany(mappedBy = "user", cascade = CascadeType.REMOVE, orphanRemoval = true)
    private List<UserTask> userTaskList;

    @JsonIgnore
    @OneToMany(mappedBy = "user", cascade = CascadeType.REMOVE, orphanRemoval = true)
    private List<Subscription> subscriptions;

    @JsonIgnore
    @OneToMany(mappedBy = "user", cascade = CascadeType.REMOVE, orphanRemoval = true)
    private List<PointsTransaction> pointsTransactions;

    @JsonIgnore
    @OneToMany(mappedBy = "user", cascade = CascadeType.REMOVE, orphanRemoval = true)
    private List<Resume> resumes;

    @JsonIgnore
    @OneToMany(mappedBy = "user", cascade = CascadeType.REMOVE, orphanRemoval = true)
    private List<Vacancy> vacancies;

    @JsonIgnore
    @OneToMany(mappedBy = "user")
    private List<Payment> payments;

    @JsonIgnore
    @OneToMany(mappedBy = "user", cascade = CascadeType.REMOVE, orphanRemoval = true)
    private List<Feedback> feedbacks;

    @JsonIgnore
    @OneToMany(mappedBy = "user", cascade = CascadeType.REMOVE, orphanRemoval = true)
    private List<ChatMessage> chatMessages;

    @JsonIgnore
    @OneToMany(mappedBy = "user", cascade = CascadeType.REMOVE, orphanRemoval = true)
    private List<Withdrawal> withdrawals;

    public enum Language {
        RU, KY, EN
    }
}
