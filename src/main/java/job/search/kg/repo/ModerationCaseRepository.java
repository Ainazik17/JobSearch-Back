package job.search.kg.repo;

import job.search.kg.entity.ModerationCase;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ModerationCaseRepository extends JpaRepository<ModerationCase, Long>, JpaSpecificationExecutor<ModerationCase> {

    @Query("""
        SELECT c FROM ModerationCase c WHERE c.kind = job.search.kg.entity.ModerationCase.Kind.COMPLAINT
          AND c.targetType = :type AND c.targetId = :id
          AND c.status IN (job.search.kg.entity.ModerationCase.Status.OPEN, job.search.kg.entity.ModerationCase.Status.ESCALATED)
    """)
    Optional<ModerationCase> findOpenComplaint(@Param("type") ModerationCase.TargetType type, @Param("id") Long id);

    boolean existsByKindAndTargetTypeAndTargetIdAndReason(ModerationCase.Kind kind, ModerationCase.TargetType type, Long id, String reason);

    List<ModerationCase> findByTargetTypeAndTargetIdOrderByCreatedAtDesc(ModerationCase.TargetType type, Long id);

    @Query("SELECT c FROM ModerationCase c WHERE c.blockUntil IS NOT NULL AND c.blockLiftedAt IS NULL AND c.blockUntil < :now")
    List<ModerationCase> findBlocksToLift(@Param("now") LocalDateTime now);

    @Query("SELECT c.status, COUNT(c) FROM ModerationCase c WHERE c.kind IN :kinds GROUP BY c.status")
    List<Object[]> countByStatus(@Param("kinds") Collection<ModerationCase.Kind> kinds);

    @Query("SELECT c.kind, COUNT(c) FROM ModerationCase c WHERE c.status IN (job.search.kg.entity.ModerationCase.Status.OPEN, job.search.kg.entity.ModerationCase.Status.ESCALATED) GROUP BY c.kind")
    List<Object[]> countOpenByKind();

    @Query("SELECT COUNT(c) FROM ModerationCase c WHERE c.status = job.search.kg.entity.ModerationCase.Status.ESCALATED")
    long countEscalated();
}
