package job.search.kg.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDateTime;

/** «Мои услуги» (DESIGN_SPEC 6.4b): исполнитель готов к подработке. Одна карточка на пользователя. */
@Entity
@Table(name = "worker_offers")
@Data
@NoArgsConstructor
@AllArgsConstructor
public class WorkerOffer {

    public static final String SKILL_SEPARATOR = "|";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @OneToOne(fetch = FetchType.LAZY)
    @JsonIgnore
    @JoinColumn(name = "user_id", nullable = false, unique = true)
    private User user;

    @ManyToOne(fetch = FetchType.LAZY)
    @JsonIgnore
    @JoinColumn(name = "city_id", nullable = false)
    private City city;

    /** Профессии через «|» */
    @Column(name = "skills", nullable = false, length = 1000)
    private String skills;

    /** null — «Договорная» */
    @Column(name = "price")
    private Integer price;

    @Enumerated(EnumType.STRING)
    @Column(name = "price_unit", nullable = false, length = 20)
    private PriceUnit priceUnit = PriceUnit.HOUR;

    /** Дни через запятую: «Пн,Вт,Сб» */
    @Column(name = "days", nullable = false, length = 40)
    private String days;

    @Column(name = "district")
    private String district;

    @Column(name = "about", columnDefinition = "TEXT")
    private String about;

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

    // ---------- Админка (ТЗ, п. 7) ----------

    @Column(name = "title")
    private String title;

    @Enumerated(EnumType.STRING)
    @Column(name = "category", length = 30)
    private Category category;

    /** Имя специалиста или название компании (иначе — имя из профиля) */
    @Column(name = "display_name")
    private String displayName;

    @Column(name = "experience")
    private String experience;

    /** «с 9:00 до 19:00» — к дням недели */
    @Column(name = "schedule_note")
    private String scheduleNote;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private Status status = Status.PUBLISHED;

    @Column(name = "status_comment", length = 500)
    private String statusComment;

    @Column(name = "created_by_admin_id")
    private Long createdByAdminId;

    @Column(name = "consent_method", length = 20)
    private String consentMethod;

    @Column(name = "consent_confirmed_at")
    private LocalDateTime consentConfirmedAt;

    public enum PriceUnit { HOUR, VISIT, SHIFT }

    /** Категории из ТЗ (п. 7) */
    public enum Category {
        ELECTRIC, PLUMBING, BUILDING, PAINTING, INSULATION, FACADE, RENOVATION, AUTO,
        FURNITURE, MOVING, CLEANING, TUTORING, COMPUTER, PHOTO_VIDEO, BEAUTY, OTHER
    }

    public enum Status { DRAFT, PENDING_REVIEW, PUBLISHED, PAUSED, ARCHIVED, REJECTED, BLOCKED }
}
