package job.search.kg.repo;

import job.search.kg.entity.SupportAttachment;
import job.search.kg.entity.SupportTicket;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface SupportAttachmentRepository extends JpaRepository<SupportAttachment, Long> {
    List<SupportAttachment> findByTicket(SupportTicket ticket);

    boolean existsByObjectKey(String objectKey);
}
