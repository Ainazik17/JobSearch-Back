package job.search.kg.repo;

import job.search.kg.entity.SubscriptionAdminAction;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SubscriptionAdminActionRepository extends JpaRepository<SubscriptionAdminAction, Long> {

    Page<SubscriptionAdminAction> findAllByOrderByCreatedAtDesc(Pageable pageable);

    Page<SubscriptionAdminAction> findByUserIdOrderByCreatedAtDesc(Long userId, Pageable pageable);
}
