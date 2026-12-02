package job.search.kg.payment;

import job.search.kg.entity.Payment;
import job.search.kg.entity.PointsTransaction;
import job.search.kg.entity.Subscription;
import job.search.kg.entity.User;
import job.search.kg.repo.PaymentRepository;
import job.search.kg.repo.PointsTransactionRepository;
import job.search.kg.repo.ResumeBoostRepository;
import job.search.kg.repo.VacancyBoostRepository;
import job.search.kg.service.pro.ProNotifications;
import job.search.kg.service.user.BoostService;
import job.search.kg.service.user.BotPointsService;
import job.search.kg.service.user.BotReferralService;
import job.search.kg.service.user.BotSubscriptionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PaymentFulfillmentServiceTest {

    private final PaymentRepository payments = mock(PaymentRepository.class);
    private final BotSubscriptionService subs = mock(BotSubscriptionService.class);
    private final BotPointsService points = mock(BotPointsService.class);
    private final BotReferralService referral = mock(BotReferralService.class);
    private final PointsTransactionRepository pointsRepo = mock(PointsTransactionRepository.class);
    private final ProNotifications notifications = mock(ProNotifications.class);
    private final PaymentFulfillmentService service = new PaymentFulfillmentService(
            payments, subs, points, referral, pointsRepo, mock(BoostService.class),
            mock(VacancyBoostRepository.class), mock(ResumeBoostRepository.class), notifications);

    private Payment payment;
    private final LocalDateTime newEnd = LocalDateTime.now().plusDays(90);

    @BeforeEach
    void setUp() {
        User user = new User();
        user.setId(1L);
        user.setTelegramId(100L);
        user.setLanguage(User.Language.RU);
        payment = new Payment();
        payment.setId(42L);
        payment.setPaymentId("pay-1");
        payment.setUser(user);
        payment.setAmount(new BigDecimal("990"));
        payment.setPlanType(Subscription.PlanType.THREE_MONTHS);
        payment.setStatus(Payment.PaymentStatus.PENDING);
        when(payments.findByPaymentIdForUpdate("pay-1")).thenReturn(Optional.of(payment));

        Subscription s = new Subscription();
        s.setId(7L);
        when(subs.extend(any(), any(), anyInt(), any(), any(), any()))
                .thenReturn(new BotSubscriptionService.Activation(s, false, null, newEnd));
        when(referral.rewardForPurchase(any(), any())).thenReturn(990);
    }

    @Test
    void successfulPaymentActivatesProCreditsBonusAndReferral() {
        var outcome = service.confirmPaid("pay-1", "tx-1", "r-1", new BigDecimal("990.00"));

        assertEquals(PaymentFulfillmentService.Outcome.ACTIVATED, outcome);
        assertEquals(Payment.PaymentStatus.SUCCESS, payment.getStatus());
        assertEquals("tx-1", payment.getTransactionId());
        assertNotNull(payment.getCompletedAt());
        verify(subs).extend(eq(payment.getUser()), eq(Subscription.PlanType.THREE_MONTHS), eq(90),
                eq(Subscription.Source.PAYMENT), eq("pay-1"), isNull());
        verify(points).addPoints(eq(100L), eq(1500), eq(PointsTransaction.TransactionType.PRO_BONUS),
                contains("Покупка WORK KG PRO"), eq(42L));
        assertEquals(1500, payment.getBonusPoints());
        assertEquals(990, payment.getReferralPoints());
        assertEquals(newEnd, payment.getSubscriptionEndDate());
        assertEquals(Boolean.FALSE, payment.getIsRenewal());
    }

    @Test
    void repeatedWebhookDoesNotExtendOrCreditAgain() {
        service.confirmPaid("pay-1", "tx-1", "r-1", new BigDecimal("990"));
        var second = service.confirmPaid("pay-1", "tx-1", "r-1", new BigDecimal("990"));

        assertEquals(PaymentFulfillmentService.Outcome.ALREADY_PROCESSED, second);
        verify(subs, times(1)).extend(any(), any(), anyInt(), any(), any(), any());
        verify(points, times(1)).addPoints(anyLong(), anyInt(), any(), anyString(), anyLong());
        verify(referral, times(1)).rewardForPurchase(any(), any());
    }

    @Test
    void bonusAlreadyInHistoryIsNotCreditedTwice() {
        when(pointsRepo.existsByTypeAndRelatedId(PointsTransaction.TransactionType.PRO_BONUS, 42L)).thenReturn(true);
        service.confirmPaid("pay-1", "tx-1", null, null);
        verify(points, never()).addPoints(anyLong(), anyInt(), any(), anyString(), anyLong());
    }

    @Test
    void amountMismatchGrantsNothing() {
        var outcome = service.confirmPaid("pay-1", "tx-1", null, new BigDecimal("1"));
        assertEquals(PaymentFulfillmentService.Outcome.AMOUNT_MISMATCH, outcome);
        assertEquals(Payment.PaymentStatus.FAILED, payment.getStatus());
        verifyNoInteractions(subs, points, referral);
    }

    @Test
    void latePaymentAfterExpiryIsStillHonoured() {
        payment.setStatus(Payment.PaymentStatus.EXPIRED);
        assertEquals(PaymentFulfillmentService.Outcome.ACTIVATED, service.confirmPaid("pay-1", "tx-1", null, null));
        assertEquals(Payment.PaymentStatus.SUCCESS, payment.getStatus());
    }

    @Test
    void failedOrCanceledPaymentGrantsNothing() {
        assertEquals(PaymentFulfillmentService.Outcome.MARKED_FAILED, service.markFailed("pay-1", "tx-1", "CANCELED"));
        assertEquals(Payment.PaymentStatus.CANCELED, payment.getStatus());
        verifyNoInteractions(subs, points, referral);
    }

    @Test
    void failureNoticeAfterSuccessDoesNotRevokeAnything() {
        payment.setStatus(Payment.PaymentStatus.SUCCESS);
        assertEquals(PaymentFulfillmentService.Outcome.IGNORED, service.markFailed("pay-1", "tx-2", "FAILED"));
        assertEquals(Payment.PaymentStatus.SUCCESS, payment.getStatus());
    }

    @Test
    void unknownPayment() {
        assertEquals(PaymentFulfillmentService.Outcome.NOT_FOUND, service.confirmPaid("nope", "tx", null, null));
    }

    // ---------- Возврат ----------

    private PointsTransaction tx(long userId, int amount, PointsTransaction.TransactionType type) {
        User u = new User();
        u.setId(userId);
        PointsTransaction t = new PointsTransaction();
        t.setUser(u);
        t.setAmount(amount);
        t.setType(type);
        return t;
    }

    @Test
    void refundClawsBackBonusAndReferralAndShortensPro() {
        payment.setStatus(Payment.PaymentStatus.SUCCESS);
        payment.setSubscriptionId(7L);
        when(pointsRepo.findFirstByTypeAndRelatedId(PointsTransaction.TransactionType.PRO_BONUS, 42L))
                .thenReturn(Optional.of(tx(1L, 1500, PointsTransaction.TransactionType.PRO_BONUS)));
        when(pointsRepo.findFirstByTypeAndRelatedId(PointsTransaction.TransactionType.REFERRAL_PRO, 42L))
                .thenReturn(Optional.of(tx(2L, 990, PointsTransaction.TransactionType.REFERRAL_PRO)));
        // у покупателя уже потрачено 300 подарочных — списать удалось только 1200
        when(points.clawback(eq(1L), eq(1500), anyString(), eq(42L), any(), any())).thenReturn(300);
        when(points.clawback(eq(2L), eq(990), anyString(), eq(42L), any(), any())).thenReturn(0);

        var r = service.refund("pay-1", "Клиент попросил", "admin@x");

        assertEquals(PaymentFulfillmentService.Outcome.REFUNDED, r.outcome());
        assertEquals(1200, r.bonusClawedBack());
        assertEquals(990, r.referralClawedBack());
        assertEquals(300, r.shortfall());
        assertEquals(Payment.PaymentStatus.REFUNDED, payment.getStatus());
        assertEquals(300, payment.getClawbackShortfall());
        assertEquals("admin@x", payment.getRefundedBy());
        // бонус: сначала подарочные, потом выводимые; реферальные — сначала выводимые
        verify(points).clawback(eq(1L), eq(1500), anyString(), eq(42L),
                eq(PointsTransaction.Wallet.GIFT), eq(PointsTransaction.Wallet.CASH));
        verify(points).clawback(eq(2L), eq(990), anyString(), eq(42L),
                eq(PointsTransaction.Wallet.CASH), eq(PointsTransaction.Wallet.GIFT));
        verify(subs).shorten(7L, 90);
    }

    @Test
    void refundIsIdempotentAndOnlyForPaid() {
        payment.setStatus(Payment.PaymentStatus.REFUNDED);
        assertEquals(PaymentFulfillmentService.Outcome.ALREADY_REFUNDED, service.refund("pay-1", "x", "a").outcome());
        payment.setStatus(Payment.PaymentStatus.PENDING);
        assertEquals(PaymentFulfillmentService.Outcome.NOT_REFUNDABLE, service.refund("pay-1", "x", "a").outcome());
        verify(points, never()).clawback(anyLong(), anyInt(), anyString(), anyLong(), any(), any());
        verify(subs, never()).shorten(any(), anyInt());
    }

    @Test
    void confirmAfterRefundDoesNotReactivate() {
        payment.setStatus(Payment.PaymentStatus.REFUNDED);
        // повторный SUCCESS-webhook после возврата не должен снова выдать PRO и бонусы
        var outcome = service.confirmPaid("pay-1", "tx-1", "r-1", new BigDecimal("990"));
        assertNotEquals(PaymentFulfillmentService.Outcome.ACTIVATED, outcome);
        verify(subs, never()).extend(any(), any(), anyInt(), any(), any(), any());
    }
}
