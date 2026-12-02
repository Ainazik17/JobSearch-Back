package job.search.kg.repo;

import job.search.kg.entity.SupportMessage;
import job.search.kg.entity.SupportTicket;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;

public interface SupportMessageRepository extends JpaRepository<SupportMessage, Long> {

    List<SupportMessage> findByTicketOrderByCreatedAtAsc(SupportTicket ticket);

    List<SupportMessage> findByTicketAndInternalFalseOrderByCreatedAtAsc(SupportTicket ticket);

    @Query("SELECT COUNT(m) FROM SupportMessage m WHERE m.ticket.user.id = :userId " +
            "AND m.authorType = job.search.kg.entity.SupportMessage.Author.USER AND m.createdAt > :since")
    long countUserMessagesSince(@Param("userId") Long userId, @Param("since") LocalDateTime since);
}
