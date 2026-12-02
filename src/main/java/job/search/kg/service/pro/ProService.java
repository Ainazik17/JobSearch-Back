package job.search.kg.service.pro;

import job.search.kg.dto.response.pro.ProPaymentResponse;
import job.search.kg.dto.response.pro.ProPlanResponse;
import job.search.kg.entity.Payment;
import job.search.kg.entity.ProEvent;
import job.search.kg.entity.Subscription;
import job.search.kg.entity.User;
import job.search.kg.exceptions.ResourceNotFoundException;
import job.search.kg.repo.PaymentRepository;
import job.search.kg.repo.ProEventRepository;
import job.search.kg.repo.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@RequiredArgsConstructor
public class ProService {

    private final PaymentRepository paymentRepository;
    private final ProEventRepository proEventRepository;
    private final UserRepository userRepository;

    public List<ProPlanResponse> plans() {
        int monthly = ProPlans.forSale(Subscription.PlanType.ONE_MONTH).price();
        return ProPlans.forSale().stream().map(p -> {
            int months = Math.max(1, p.days() / 30);
            int perMonth = Math.round((float) p.price() / months);
            int savings = Math.max(0, Math.round(100f * (monthly * months - p.price()) / (monthly * months)));
            return new ProPlanResponse(p.type(), ProPlans.title(p.type()), p.price(), ProPlans.CURRENCY, p.days(),
                    p.bonusPoints(), p.bonusPoints() / ProPlans.POINTS_PER_SOM, perMonth, savings, p.badge());
        }).toList();
    }

    @Transactional(readOnly = true)
    public List<ProPaymentResponse> history(Long telegramId) {
        User user = user(telegramId);
        return paymentRepository.findByUserIdAndPlanTypeIsNotNullOrderByCreatedAtDesc(user.getId()).stream()
                .map(p -> toResponse(p, false))
                .toList();
    }

    /** Статус одного платежа пользователя — экран «Проверяем оплату» опрашивает его */
    @Transactional(readOnly = true)
    public ProPaymentResponse payment(Long telegramId, String paymentId) {
        Payment p = paymentRepository.findByPaymentId(paymentId)
                .filter(x -> x.getUser() != null && telegramId.equals(x.getUser().getTelegramId()))
                .orElseThrow(() -> new ResourceNotFoundException("Платёж не найден"));
        return toResponse(p, p.getStatus() == Payment.PaymentStatus.PENDING);
    }

    @Transactional
    public void track(Long telegramId, ProEvent.Type type, Subscription.PlanType planType) {
        if (type == null) throw new IllegalArgumentException("event is required");
        ProEvent e = new ProEvent();
        userRepository.findByTelegramId(telegramId).ifPresent(u -> e.setUserId(u.getId()));
        e.setEvent(type);
        e.setPlanType(type == ProEvent.Type.PLAN_SELECT ? planType : null);
        proEventRepository.save(e);
    }

    static ProPaymentResponse toResponse(Payment p, boolean withUrl) {
        return new ProPaymentResponse(
                p.getPaymentId(),
                p.getPlanType(),
                p.getPlanType() != null ? ProPlans.title(p.getPlanType()) : null,
                p.getAmount(),
                p.getCurrency(),
                p.getStatus(),
                p.getCreatedAt(),
                p.getCompletedAt(),
                p.getBonusPoints(),
                p.getIsRenewal(),
                p.getSubscriptionEndDate(),
                withUrl ? p.getPaymentUrl() : null
        );
    }

    private User user(Long telegramId) {
        return userRepository.findByTelegramId(telegramId)
                .orElseThrow(() -> new ResourceNotFoundException("Пользователь не найден"));
    }
}
