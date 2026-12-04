package job.search.kg.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/** Единый журнал действий сотрудников (ТЗ, п. 12). Таблица защищена триггером от изменения и удаления. */
@Entity
@Table(name = "admin_audit")
@Getter
@Setter
@NoArgsConstructor
public class AdminAudit {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "admin_id")
    private Long adminId;
    @Column(name = "admin_email")
    private String adminEmail;
    @Column(name = "admin_role", length = 30)
    private String adminRole;

    @Column(nullable = false, length = 50)
    private String action;
    @Column(name = "entity_type", length = 40)
    private String entityType;
    @Column(name = "entity_id")
    private Long entityId;
    @Column(length = 1000)
    private String summary;
    /** Что изменилось: «поле: было → стало» построчно */
    @Column(columnDefinition = "text")
    private String changes;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;
}
