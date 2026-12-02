package job.search.kg.repo;

import job.search.kg.entity.SupportAudit;
import job.search.kg.entity.SupportTicket;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface SupportAuditRepository extends JpaRepository<SupportAudit, Long> {
    List<SupportAudit> findByTicketOrderByCreatedAtDesc(SupportTicket ticket);

    Page<SupportAudit> findAllByOrderByCreatedAtDesc(Pageable pageable);
}
