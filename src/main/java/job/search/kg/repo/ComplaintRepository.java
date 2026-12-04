package job.search.kg.repo;

import job.search.kg.entity.Complaint;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;

public interface ComplaintRepository extends JpaRepository<Complaint, Long> {

    @Query("SELECT c FROM Complaint c JOIN FETCH c.reporter WHERE c.moderationCase.id = :caseId ORDER BY c.createdAt DESC")
    List<Complaint> findForCase(@Param("caseId") Long caseId);

    boolean existsByModerationCaseIdAndReporterId(Long caseId, Long reporterId);

    long countByReporterIdAndCreatedAtAfter(Long reporterId, LocalDateTime after);

    @Query("SELECT COUNT(c) FROM Complaint c WHERE c.createdAt >= :from AND c.createdAt < :to")
    long countBetween(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);
}
