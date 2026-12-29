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
@Table(name = "vacancies")
@Data
@NoArgsConstructor
@AllArgsConstructor
public class Vacancy {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JsonIgnore
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Column(name = "title", nullable = false)
    private String title;

    @Column(name = "description", columnDefinition = "TEXT")
    private String description;

    @Column(name = "salary", length = 100)
    private String salary;

    @Column(name = "company_name")
    private String companyName;

    /** Логотип для вакансии без профиля компании (ставит администратор); null — логотип компании автора */
    @JsonIgnore
    @Column(name = "company_logo_url", length = 500)
    private String companyLogoUrl;

    @Column(name = "phone", length = 20)
    private String phone;

    @ManyToOne(fetch = FetchType.LAZY)
    @JsonIgnore
    @JoinColumn(name = "city_id", nullable = false)
    private City city;

    @ManyToOne(fetch = FetchType.LAZY)
    @JsonIgnore
    @JoinColumn(name = "category_id", nullable = false)
    private Category category;

    @ManyToOne(fetch = FetchType.LAZY)
    @JsonIgnore
    @JoinColumn(name = "subcategory_id", nullable = false)
    private Subcategory subcategory;

    @Column(name = "is_active", nullable = false)
    private Boolean isActive = true;

    /** Жизненный цикл (админка): опубликована = видна в приложении и боте (is_active = true) */
    public enum ModerationStatus { DRAFT, PENDING_REVIEW, PUBLISHED, PAUSED, EXPIRED, ARCHIVED, REJECTED, BLOCKED }

    @Enumerated(EnumType.STRING)
    @Column(name = "moderation_status", nullable = false, length = 20)
    private ModerationStatus moderationStatus = ModerationStatus.PUBLISHED;

    @Column(name = "moderation_comment", length = 500)
    private String moderationComment;

    @Column(name = "district")
    private String district;

    /** Сколько сотрудников нужно */
    @Column(name = "headcount")
    private Integer headcount;

    @Column(name = "salary_from")
    private Integer salaryFrom;

    @Column(name = "salary_to")
    private Integer salaryTo;

    @Column(name = "requirements", columnDefinition = "text")
    private String requirements;

    @Column(name = "duties", columnDefinition = "text")
    private String duties;

    /** «Дополнительная информация» из формы оператора; description = она + обязанности + требования (для приложения и бота) */
    @Column(name = "additional_info", columnDefinition = "text")
    private String additionalInfo;

    @Column(name = "created_by_admin_id")
    private Long createdByAdminId;

    @Column(name = "consent_method", length = 20)
    private String consentMethod;

    @Column(name = "consent_confirmed_at")
    private LocalDateTime consentConfirmedAt;

    @Column(name = "published_at")
    private LocalDateTime publishedAt;

    /** До какого числа опубликована; null — без срока (вакансии, созданные самими пользователями) */
    @Column(name = "expires_at")
    private LocalDateTime expiresAt;

    @Column(name = "min_age")
    private Integer minAge;

    @Column(name = "max_age")
    private Integer maxAge;

    @Enumerated(EnumType.STRING)
    @Column(name = "preferred_gender")
    private GenderPreference preferredGender = GenderPreference.ANY;

    private String address;

    private String schedule;

    private Integer experienceInYear;

    /** Голосовое к объявлению: ссылка в хранилище и длительность, сек */
    @Column(name = "voice_url", length = 500)
    private String voiceUrl;

    @Column(name = "voice_duration")
    private Integer voiceDuration;

    /** Итог набора: HIRED / NONE / OUTSIDE (Сделки → «Закрыть набор») */
    @Column(name = "close_result", length = 10)
    private String closeResult;

    @Column(name = "closed_at")
    private LocalDateTime closedAt;

    @Column(name = "latitude")
    private Double latitude;

    @Column(name = "longitude")
    private Double longitude;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @JsonIgnore
    @OneToOne(mappedBy = "vacancy", cascade = CascadeType.REMOVE, orphanRemoval = true)
    private VacancyStatistics statistics;

    @JsonIgnore
    @OneToMany(mappedBy = "vacancy", cascade = CascadeType.REMOVE, orphanRemoval = true)
    private List<VacancyMedia> vacancyMediaList;

    @JsonIgnore
    @OneToMany(mappedBy = "vacancy", cascade = CascadeType.REMOVE, orphanRemoval = true)
    private List<VacancyBoost> vacancyBoosts;

    public enum GenderPreference {
        MALE,       // Только мужчины
        FEMALE,     // Только женщины
        ANY         // Без разницы
    }
}
