package job.search.kg.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDate;
import java.time.LocalDateTime;

/** Разовое задание (DESIGN_SPEC 6.4): «нужен человек на пару часов или день». */
@Entity
@Table(name = "gigs")
@Data
@NoArgsConstructor
@AllArgsConstructor
public class Gig {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JsonIgnore
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @ManyToOne(fetch = FetchType.LAZY)
    @JsonIgnore
    @JoinColumn(name = "city_id", nullable = false)
    private City city;

    @Column(name = "title", nullable = false)
    private String title;

    @Column(name = "work_date", nullable = false)
    private LocalDate workDate;

    @Column(name = "time_text", length = 120)
    private String timeText;

    @Column(name = "pay", nullable = false)
    private Integer pay;

    @Enumerated(EnumType.STRING)
    @Column(name = "pay_unit", nullable = false, length = 20)
    private PayUnit payUnit = PayUnit.TOTAL;

    @Column(name = "people_count", nullable = false, length = 5)
    private String peopleCount = "1";

    @Column(name = "address", nullable = false)
    private String address;

    private Double latitude;
    private Double longitude;

    /** Голосовое к объявлению: ссылка в хранилище и длительность, сек */
    @Column(name = "voice_url", length = 500)
    private String voiceUrl;

    @Column(name = "voice_duration")
    private Integer voiceDuration;

    @Column(name = "urgent", nullable = false)
    private Boolean urgent = false;

    @Column(name = "phone", length = 20)
    private String phone;

    @Column(name = "is_active", nullable = false)
    private Boolean isActive = true;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    // ---------- Админка (ТЗ, п. 6) ----------

    @Enumerated(EnumType.STRING)
    @Column(name = "category", length = 30)
    private Category category;

    @Column(name = "description", columnDefinition = "TEXT")
    private String description;

    @Column(name = "district")
    private String district;

    @Column(name = "requirements", columnDefinition = "TEXT")
    private String requirements;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private Status status = Status.ACTIVE;

    @Column(name = "status_comment", length = 500)
    private String statusComment;

    @Column(name = "created_by_admin_id")
    private Long createdByAdminId;

    @Column(name = "consent_method", length = 20)
    private String consentMethod;

    @Column(name = "consent_confirmed_at")
    private LocalDateTime consentConfirmedAt;

    public enum PayUnit { TOTAL, HOUR, SHIFT }

    /** Категории из ТЗ (п. 6) */
    public enum Category { LOADERS, CONSTRUCTION, CLEANING, COURIER, REPAIR, HOUSEHOLD, PROMO, EVENTS, AGRO, DRIVERS, ONLINE, OTHER }

    /**
     * NEW — новое (черновик оператора), PENDING_REVIEW — ждёт проверки старшего, ACTIVE — в ленте,
     * HAS_RESPONSES — в ленте, с ним уже связывались, EXECUTOR_CHOSEN / IN_PROGRESS / DONE / CANCELLED / ARCHIVED — снято с ленты,
     * REJECTED — возвращено на исправление, BLOCKED — заблокировано модератором.
     */
    public enum Status {
        NEW, PENDING_REVIEW, ACTIVE, HAS_RESPONSES, EXECUTOR_CHOSEN, IN_PROGRESS, DONE, CANCELLED, ARCHIVED, REJECTED, BLOCKED;

        public boolean visible() {
            return this == ACTIVE || this == HAS_RESPONSES;
        }
    }
}
