package job.search.kg.service.user;

import job.search.kg.dto.request.user.UserRegistrationRequest;
import job.search.kg.entity.Payment;
import job.search.kg.entity.PointsTransaction;
import job.search.kg.entity.PointsTransaction.TransactionType;
import job.search.kg.entity.User;
import job.search.kg.exceptions.UserAlreadyExistsException;
import job.search.kg.repo.PaymentRepository;
import job.search.kg.repo.PointsTransactionRepository;
import job.search.kg.repo.UserRepository;
import job.search.kg.telegram.TelegramService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BotReferralRulesTest {

    private final PaymentRepository payments = mock(PaymentRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final BotPointsService points = mock(BotPointsService.class);
    private final PointsTransactionRepository transactions = mock(PointsTransactionRepository.class);
    private final BotReferralService service = new BotReferralService(users,
            points, mock(TelegramService.class), transactions, payments);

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

    private void registered() {
        when(users.findByTelegramId(101L)).thenReturn(Optional.of(referrer));
        when(users.findByTelegramIdForUpdate(102L)).thenReturn(Optional.of(buyer));
    }

    private void verifyReferrerPaid(int times) {
        verify(points, times(times)).addPoints(101L, 20, TransactionType.REFERRAL, "Приглашён друг", 2L);
    }

    @Test
    void inviteGivesTwentyGiftPointsToReferrerAndFiftyToFriend() {
        registered();
        service.processReferral(101L, 102L);
        verifyReferrerPaid(1);
        verify(points).addPoints(102L, 50, TransactionType.REFERRAL, "Регистрация по реферальной ссылке", 2L);
        assertEquals(PointsTransaction.Wallet.GIFT, PointsTransaction.creditWalletFor(TransactionType.REFERRAL));
    }

    @Test
    void inviteIsRewardedOnlyOnce() {
        registered();
        when(transactions.existsByTypeAndRelatedId(TransactionType.REFERRAL, 2L)).thenReturn(true);
        service.processReferral(101L, 102L);
        verifyNoInteractions(points);
    }

    @Test
    void inviteIgnoredWhenReferrerIsNotRecorded() {
        registered();
        buyer.setReferrer(null);
        service.processReferral(101L, 102L);
        verifyNoInteractions(points);
    }

    @Test
    void blockedReferrerGetsNothingForInvite() {
        registered();
        referrer.setReferralBlocked(true);
        service.processReferral(101L, 102L);
        verifyReferrerPaid(0);
    }

    private BotUserService userService() {
        return new BotUserService(users, mock(job.search.kg.service.ops.OperatorPeopleService.class),
                service, points, mock(UserContactService.class));
    }

    private UserRegistrationRequest lateRequest() {
        registered();
        buyer.setReferrer(null);
        when(users.existsByTelegramId(102L)).thenReturn(true);
        when(users.findByReferralCode("ref_a")).thenReturn(Optional.of(referrer));
        UserRegistrationRequest rq = new UserRegistrationRequest();
        rq.setTelegramId(102L);
        rq.setReferralCode("ref_a");
        return rq;
    }

    @Test
    void lateCodeCountsForFreshAccount() {
        UserRegistrationRequest rq = lateRequest();
        buyer.setCreatedAt(LocalDateTime.now().minusMinutes(5));
        assertThrows(UserAlreadyExistsException.class, () -> userService().registerUser(rq));
        assertEquals(referrer, buyer.getReferrer());
        verifyReferrerPaid(1);
    }

    @Test
    void lateCodeIgnoredForOldAccount() {
        UserRegistrationRequest rq = lateRequest();
        buyer.setCreatedAt(LocalDateTime.now().minusDays(2));
        assertThrows(UserAlreadyExistsException.class, () -> userService().registerUser(rq));
        assertNull(buyer.getReferrer());
        verifyNoInteractions(points);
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
