package job.search.kg.service.admin;

import job.search.kg.dto.request.admin.GrantSubscriptionRequest;
import job.search.kg.dto.request.admin.ProGrantRequest;
import job.search.kg.entity.Subscription;
import job.search.kg.repo.SubscriptionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/** Старые эндпоинты /api/admin/subscriptions — выдача и отключение идут через AdminProService (продление + журнал). */
@Service
@RequiredArgsConstructor
public class AdminSubscriptionService {

    private final SubscriptionRepository subscriptionRepository;
    private final AdminProService adminProService;

    @Transactional(readOnly = true)
    public Page<Subscription> getAllSubscriptions(Pageable pageable) {
        return subscriptionRepository.findAll(pageable);
    }

    @Transactional
    public Subscription grantSubscription(GrantSubscriptionRequest request, String adminEmail) {
        ProGrantRequest r = new ProGrantRequest();
        r.setTelegramId(request.getTelegramId());
        r.setUsername(request.getUsername());
        r.setPlanType(request.getPlanType());
        r.setReason(request.getReason());
        return adminProService.grant(r, adminEmail);
    }

    @Transactional
    public void deactivateSubscription(Long subscriptionId, String adminEmail) {
        adminProService.deactivate(subscriptionId, null, adminEmail);
    }

    @Transactional(readOnly = true)
    public Long countActiveSubscriptions() {
        return subscriptionRepository.countActive(LocalDateTime.now());
    }
}
