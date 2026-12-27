package job.search.kg.scheduler;

import job.search.kg.entity.Subscription;
import job.search.kg.entity.User;
import job.search.kg.repo.SubscriptionRepository;
import job.search.kg.service.pro.ProNotifications;
import job.search.kg.service.user.BotSubscriptionService;
import job.search.kg.util.AfterCommit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Перевод на FREE после окончания PRO. Доступ и так закрывается ровно в end_date
 * (проверка активности смотрит на end_date > now), здесь только снимаем флаг и сообщаем пользователю.
 * Ошибки платёжной системы сюда не влияют: срок меняется только подтверждёнными оплатами.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class SubscriptionScheduler {

    private final SubscriptionRepository subscriptionRepository;
    private final ProNotifications notifications;
    private final BotSubscriptionService subscriptionService;

    @Scheduled(cron = "0 5 * * * ?") // каждый час
    @Transactional
    public void deactivateExpiredSubscriptions() {
        LocalDateTime now = LocalDateTime.now();
        List<Subscription> expired = subscriptionRepository.findExpiredStillActive(now);
        if (expired.isEmpty()) return;

        // В бесплатном режиме не пишем «PRO закончился, продлите» — доступ остаётся
        boolean notify = !subscriptionService.isFreeMode();
        for (Subscription sub : expired) {
            sub.setIsActive(false);
            if (!notify) continue;
            User user = sub.getUser();
            // Сообщаем, только если у пользователя не осталось другой действующей подписки
            if (subscriptionRepository.findActiveSubscription(user, now).filter(s -> !s.getId().equals(sub.getId())).isEmpty()) {
                Long tg = user.getTelegramId();
                User.Language lang = user.getLanguage();
                AfterCommit.run(() -> notifications.sendExpired(tg, lang));
            }
        }
        subscriptionRepository.saveAll(expired);
        log.info("Deactivated {} expired subscriptions", expired.size());
    }
}
