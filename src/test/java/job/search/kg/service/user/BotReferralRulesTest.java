package job.search.kg.service.user;

import job.search.kg.entity.Payment;
import job.search.kg.entity.User;
import job.search.kg.repo.PaymentRepository;
import job.search.kg.repo.PointsTransactionRepository;
import job.search.kg.repo.UserRepository;
import job.search.kg.telegram.TelegramService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BotReferralRulesTest {

    private final PaymentRepository payments = mock(PaymentRepository.class);
    private final BotReferralService service = new BotReferralService(mock(UserRepository.class),
            mock(BotPointsService.class), mock(TelegramService.class), mock(PointsTransactionRepository.class), payments);

    private User referrer;
    private User buyer;
    private Payment payment;

    @BeforeEach
    void setUp() {
        referrer = user(1L);
        buyer = user(2L);
        buyer.setReferrer(referrer);
        payment = new Payment();
        payment.setCompletedAt(LocalDateTime.now());
    }

    private static User user(long id) {
        User u = new User();
        u.setId(id);
        u.setTelegramId(100 + id);
        return u;
    }

    @Test
    void paysWithinFirstTwelveMonths() {
        when(payments.findFirstProPaymentAt(buyer)).thenReturn(LocalDateTime.now().minusMonths(11));
        assertNull(service.skipReason(buyer, referrer, payment));
    }

    @Test
    void stopsAfterTwelveMonthsFromFirstPurchase() {
        when(payments.findFirstProPaymentAt(buyer)).thenReturn(LocalDateTime.now().minusMonths(12).minusDays(1));
        assertEquals("WINDOW_EXPIRED", service.skipReason(buyer, referrer, payment));
    }

    @Test
    void firstPurchaseAlwaysPays() {
        when(payments.findFirstProPaymentAt(buyer)).thenReturn(null);
        assertNull(service.skipReason(buyer, referrer, payment));
    }

    @Test
    void blocksSelfCircularBannedAndBlockedReferrers() {
        assertEquals("SELF_REFERRAL", service.skipReason(buyer, buyer, payment));
        referrer.setReferrer(buyer);
        assertEquals("CIRCULAR_REFERRAL", service.skipReason(buyer, referrer, payment));
        referrer.setReferrer(null);
        referrer.setIsBanned(true);
        assertEquals("REFERRER_BANNED", service.skipReason(buyer, referrer, payment));
        referrer.setIsBanned(false);
        referrer.setReferralBlocked(true);
        assertEquals("REFERRER_BLOCKED", service.skipReason(buyer, referrer, payment));
    }
}
