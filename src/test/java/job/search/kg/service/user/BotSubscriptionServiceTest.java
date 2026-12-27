package job.search.kg.service.user;

import job.search.kg.entity.Subscription;
import job.search.kg.entity.User;
import job.search.kg.repo.SubscriptionRepository;
import job.search.kg.repo.UserRepository;
import job.search.kg.service.settings.AppSettings;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class BotSubscriptionServiceTest {

    private final SubscriptionRepository subs = mock(SubscriptionRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final AppSettings settings = mock(AppSettings.class);
    private final BotSubscriptionService service = new BotSubscriptionService(subs, users, settings);

    private User user() {
        User u = new User();
        u.setId(1L);
        u.setTelegramId(100L);
        return u;
    }

    @Test
    void newPurchaseStartsNowForPlanDays() {
        when(subs.findActiveSubscription(any(), any())).thenReturn(Optional.empty());
        var a = service.extend(user(), Subscription.PlanType.THREE_MONTHS, 90, Subscription.Source.PAYMENT, "p1", null);

        assertFalse(a.renewal());
        Subscription s = a.subscription();
        assertEquals(90, Duration.between(s.getStartDate(), s.getEndDate()).toDays());
        assertTrue(Duration.between(LocalDateTime.now(), s.getStartDate()).abs().toSeconds() < 5);
        assertEquals(Subscription.Source.PAYMENT, s.getSource());
        verify(users).findByIdForUpdate(1L); // строка пользователя заблокирована
        verify(subs).save(s);
    }

    @Test
    void renewalAddsDaysToRemainingTermInsteadOfResetting() {
        Subscription current = new Subscription();
        current.setId(5L);
        current.setStartDate(LocalDateTime.now().minusDays(10));
        LocalDateTime end = LocalDateTime.now().plusDays(20);
        current.setEndDate(end);
        current.setIsActive(true);
        current.setPlanType(Subscription.PlanType.ONE_MONTH);
        when(subs.findActiveSubscription(any(), any())).thenReturn(Optional.of(current));

        var a = service.extend(user(), Subscription.PlanType.SIX_MONTHS, 180, Subscription.Source.PAYMENT, "p2", null);

        assertTrue(a.renewal());
        assertSame(current, a.subscription());
        assertEquals(end, a.endDateBefore());
        assertEquals(end.plusDays(180), current.getEndDate()); // 20 оставшихся + 180
        assertEquals(Subscription.PlanType.SIX_MONTHS, current.getPlanType());
        assertEquals("p2", current.getPaymentId());
        verify(subs, never()).delete(any(Subscription.class));
    }

    @Test
    void statusShowsFreeWhenNoSubscription() {
        when(users.findByTelegramId(100L)).thenReturn(Optional.of(user()));
        when(subs.findActiveSubscription(any(), any())).thenReturn(Optional.empty());
        var r = service.getSubscriptionStatus(100L);
        assertEquals("FREE", r.getStatus());
        assertFalse(r.getHasActiveSubscription());
    }

    @Test
    void freeModeOpensAccessToEveryRegisteredUser() {
        when(users.findByTelegramId(100L)).thenReturn(Optional.of(user()));
        when(subs.findActiveSubscription(any(), any())).thenReturn(Optional.empty());
        assertFalse(service.hasActiveSubscription(100L));

        when(settings.getBool(AppSettings.FREE_MODE)).thenReturn(true);
        assertTrue(service.hasActiveSubscription(100L));
        var r = service.getSubscriptionStatus(100L);
        assertTrue(r.getFreeMode());
        assertFalse(r.getHasActiveSubscription()); // настоящей подписки нет
    }

    @Test
    void statusRoundsPartialDayUp() {
        Subscription s = new Subscription();
        s.setPlanType(Subscription.PlanType.ONE_MONTH);
        s.setStartDate(LocalDateTime.now().minusDays(29));
        s.setEndDate(LocalDateTime.now().plusHours(5));
        when(users.findByTelegramId(100L)).thenReturn(Optional.of(user()));
        when(subs.findActiveSubscription(any(), any())).thenReturn(Optional.of(s));
        var r = service.getSubscriptionStatus(100L);
        assertEquals("PRO", r.getStatus());
        assertEquals(1L, r.getDaysLeft());
        assertEquals("1 месяц", r.getPlanTitle());
    }
}
