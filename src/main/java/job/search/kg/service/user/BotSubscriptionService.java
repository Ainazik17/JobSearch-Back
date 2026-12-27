package job.search.kg.service.user;


import job.search.kg.dto.response.user.SubscriptionStatusResponse;
import job.search.kg.entity.Admin;
import job.search.kg.entity.Subscription;
import job.search.kg.entity.User;
import job.search.kg.exceptions.ResourceNotFoundException;
import job.search.kg.repo.SubscriptionRepository;
import job.search.kg.repo.UserRepository;
import job.search.kg.service.pro.ProPlans;
import job.search.kg.service.settings.AppSettings;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Optional;

@Slf4j
@Service
@RequiredArgsConstructor
public class BotSubscriptionService {

    private final SubscriptionRepository subscriptionRepository;
    private final UserRepository userRepository;
    private final AppSettings settings;

    /** Бесплатный режим (Настройки → Тарифы): платный доступ открыт всем */
    public boolean isFreeMode() {
        return settings.getBool(AppSettings.FREE_MODE);
    }

    /** Итог активации/продления: какая подписка, была ли до этого активной, конец до и после */
    public record Activation(Subscription subscription, boolean renewal,
                             LocalDateTime endDateBefore, LocalDateTime endDateAfter) {
    }

    /** Есть ли доступ к платным функциям: действующий PRO или бесплатный режим */
    @Transactional(readOnly = true)
    public boolean hasActiveSubscription(Long telegramId) {
        User user = userRepository.findByTelegramId(telegramId)
                .orElseThrow(() -> new ResourceNotFoundException("Пользователь не найден"));

        if (isFreeMode()) return true;

        Optional<Subscription> subscription = subscriptionRepository
                .findActiveSubscription(user, LocalDateTime.now());

        return subscription.isPresent();
    }

    @Transactional(readOnly = true)
    public SubscriptionStatusResponse getSubscriptionStatus(Long telegramId) {
        User user = userRepository.findByTelegramId(telegramId)
                .orElseThrow(() -> new ResourceNotFoundException("Пользователь не найден"));

        LocalDateTime now = LocalDateTime.now();
        Optional<Subscription> activeSubscription = subscriptionRepository.findActiveSubscription(user, now);

        SubscriptionStatusResponse response = new SubscriptionStatusResponse();
        response.setFreeMode(isFreeMode());

        if (activeSubscription.isPresent()) {
            Subscription sub = activeSubscription.get();
            Duration left = Duration.between(now, sub.getEndDate());
            response.setHasActiveSubscription(true);
            response.setStatus("PRO");
            response.setPlanType(sub.getPlanType());
            response.setPlanTitle(ProPlans.title(sub.getPlanType()));
            response.setSource(sub.getSource());
            response.setStartDate(sub.getStartDate());
            response.setEndDate(sub.getEndDate());
            // Неполный день считаем днём: «осталось 1 день», пока не наступил конец
            response.setDaysLeft((left.toHours() + 23) / 24);
            response.setHoursLeft(left.toHours());
        } else {
            response.setHasActiveSubscription(false);
            response.setStatus("FREE");
            response.setDaysLeft(0L);
            response.setHoursLeft(0L);
        }

        return response;
    }

    /** Совместимость: покупка за баллы и старые вызовы. Теперь продлевает, а не удаляет действующую. */
    @Transactional
    public void createSubscription(Long telegramId, Subscription.PlanType planType, String paymentId) {
        User user = userRepository.findByTelegramId(telegramId)
                .orElseThrow(() -> new ResourceNotFoundException("Пользователь не найден"));
        Subscription.Source source = paymentId != null && paymentId.startsWith("POINTS_PAYMENT_")
                ? Subscription.Source.POINTS : Subscription.Source.PAYMENT;
        extend(user, planType, ProPlans.days(planType), source, paymentId, null);
    }

    /**
     * Активирует PRO или продлевает действующий: дни добавляются к оставшемуся сроку,
     * а не отсчитываются заново. Строка пользователя блокируется, чтобы два одновременных
     * подтверждения оплаты не прочитали один и тот же конец срока.
     */
    @Transactional
    public Activation extend(User user, Subscription.PlanType planType, int days,
                             Subscription.Source source, String paymentId, Admin admin) {
        if (days <= 0) throw new IllegalArgumentException("days must be positive");
        userRepository.findByIdForUpdate(user.getId());

        LocalDateTime now = LocalDateTime.now();
        Optional<Subscription> current = subscriptionRepository.findActiveSubscription(user, now);

        if (current.isPresent()) {
            Subscription sub = current.get();
            LocalDateTime before = sub.getEndDate();
            sub.setEndDate(before.plusDays(days));
            sub.setPlanType(planType);
            if (paymentId != null) sub.setPaymentId(paymentId);
            if (admin != null) sub.setGrantedByAdmin(admin);
            if (source == Subscription.Source.PAYMENT) sub.setSource(Subscription.Source.PAYMENT);
            subscriptionRepository.save(sub);
            log.info("PRO extended: user={}, plan={}, +{}d, end {} -> {}", user.getTelegramId(), planType, days, before, sub.getEndDate());
            return new Activation(sub, true, before, sub.getEndDate());
        }

        Subscription sub = new Subscription();
        sub.setUser(user);
        sub.setPlanType(planType);
        sub.setStartDate(now);
        sub.setEndDate(now.plusDays(days));
        sub.setIsActive(true);
        sub.setPaymentId(paymentId);
        sub.setGrantedByAdmin(admin);
        sub.setSource(source);
        subscriptionRepository.save(sub);
        log.info("PRO activated: user={}, plan={}, {}d, until {}", user.getTelegramId(), planType, days, sub.getEndDate());
        return new Activation(sub, false, null, sub.getEndDate());
    }

    /**
     * Возврат платежа: срок подписки уменьшается на оплаченные дни. Если срок закончился — подписка выключается.
     *
     * @return новая дата окончания (null — подписки нет)
     */
    @Transactional
    public LocalDateTime shorten(Long subscriptionId, int days) {
        if (subscriptionId == null) return null;
        Subscription sub = subscriptionRepository.findById(subscriptionId).orElse(null);
        if (sub == null) return null;
        userRepository.findByIdForUpdate(sub.getUser().getId());
        LocalDateTime end = sub.getEndDate().minusDays(days);
        sub.setEndDate(end);
        if (!end.isAfter(LocalDateTime.now())) sub.setIsActive(false);
        sub.setUpdatedAt(LocalDateTime.now());
        subscriptionRepository.save(sub);
        log.info("PRO shortened by refund: subscription={}, -{}d, end={}, active={}", subscriptionId, days, end, sub.getIsActive());
        return end;
    }
}
