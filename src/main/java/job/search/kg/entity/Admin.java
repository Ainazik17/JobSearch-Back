package job.search.kg.entity;


import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDateTime;

@Entity
@Table(name = "admins")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Admin {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "email", unique = true, nullable = false)
    private String email;

    @Column(name = "password_hash", nullable = false)
    private String passwordHash;

    @Column(name = "name", nullable = false)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(name = "role", nullable = false)
    private AdminRole role = AdminRole.ADMIN;

    @Column(name = "is_active", nullable = false)
    private Boolean isActive = true;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "last_login")
    private LocalDateTime lastLogin;

    /** Роли сотрудников (ТЗ, п. 9). Права — см. StaffAccess и SecurityConfig. */
    public enum AdminRole {
        ADMIN,            // полный доступ: финансы, сотрудники, настройки
        SENIOR_OPERATOR,  // оператор + контроль сотрудников, модерация, сложные обращения
        OPERATOR          // анкеты, вакансии, задания, услуги, техподдержка
    }

    @Column(name = "blocked_reason", length = 500)
    private String blockedReason;

    /** Права сверх роли через запятую (выдаёт администратор): finance.view, staff.stats, audit.all */
    @Column(name = "extra_permissions", length = 500)
    private String extraPermissions;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;
}
