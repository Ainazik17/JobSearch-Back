package job.search.kg.repo;

import job.search.kg.entity.SupportTicket;
import job.search.kg.entity.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface SupportTicketRepository extends JpaRepository<SupportTicket, Long>, JpaSpecificationExecutor<SupportTicket> {

    List<SupportTicket> findByUserOrderByUpdatedAtDesc(User user);

    Optional<SupportTicket> findByIdAndUser(Long id, User user);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT t FROM SupportTicket t WHERE t.id = :id")
    Optional<SupportTicket> findByIdForUpdate(@Param("id") Long id);

    long countByUserAndStatusIn(User user, Collection<SupportTicket.Status> statuses);

    long countByUserAndCreatedAtAfter(User user, LocalDateTime since);

    boolean existsByUserAndDescriptionAndCreatedAtAfter(User user, String description, LocalDateTime since);

    long countByUserAndUnreadForUserTrue(User user);

    @Query("SELECT t.status, COUNT(t) FROM SupportTicket t GROUP BY t.status")
    List<Object[]> countByStatus();

    @Query("SELECT COUNT(t) FROM SupportTicket t WHERE t.firstResponseAt IS NULL AND t.status = job.search.kg.entity.SupportTicket.Status.NEW AND t.createdAt < :before")
    long countWaitingFirstResponseSince(@Param("before") LocalDateTime before);

    @Query("SELECT COUNT(t) FROM SupportTicket t WHERE t.status IN (job.search.kg.entity.SupportTicket.Status.NEW, " +
            "job.search.kg.entity.SupportTicket.Status.IN_PROGRESS) AND t.createdAt < :before")
    long countOpenOlderThan(@Param("before") LocalDateTime before);

    @Query("SELECT AVG(t.rating) FROM SupportTicket t WHERE t.rating IS NOT NULL AND t.createdAt >= :from")
    Double avgRatingSince(@Param("from") LocalDateTime from);

    @Query("SELECT t FROM SupportTicket t WHERE t.firstResponseAt IS NOT NULL AND t.createdAt >= :from")
    List<SupportTicket> findAnsweredSince(@Param("from") LocalDateTime from);

    /** По ответственным: id, среднее время первого ответа (мин), средняя оценка */
    @Query(value = "SELECT assigned_admin_id, AVG(EXTRACT(EPOCH FROM (first_response_at - created_at)) / 60.0), AVG(rating) " +
            "FROM support_tickets WHERE assigned_admin_id IS NOT NULL AND created_at >= :from AND created_at < :to " +
            "GROUP BY assigned_admin_id", nativeQuery = true)
    List<Object[]> qualityByOperator(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);
}
