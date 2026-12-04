package job.search.kg.repo;

import job.search.kg.entity.AdminAudit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;

public interface AdminAuditRepository extends JpaRepository<AdminAudit, Long>, JpaSpecificationExecutor<AdminAudit> {

    /** Действия сотрудников за период: adminId, action, count — для статистики операторов */
    @Query("SELECT a.adminId, a.action, COUNT(a) FROM AdminAudit a WHERE a.createdAt >= :from AND a.createdAt < :to " +
            "AND a.adminId IS NOT NULL GROUP BY a.adminId, a.action")
    List<Object[]> countByAdminAndAction(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    @Query("SELECT a.adminId, COUNT(a) FROM AdminAudit a WHERE a.action = 'SUPPORT_STATUS' AND a.summary LIKE '%→ RESOLVED' " +
            "AND a.createdAt >= :from AND a.createdAt < :to GROUP BY a.adminId")
    List<Object[]> countResolvedByAdmin(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);
}
