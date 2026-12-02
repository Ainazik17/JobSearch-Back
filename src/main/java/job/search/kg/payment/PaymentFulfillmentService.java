package job.search.kg.payment;

import job.search.kg.entity.Payment;
import job.search.kg.entity.PointsTransaction;
import job.search.kg.entity.ResumeBoost;
import job.search.kg.entity.Subscription;
import job.search.kg.entity.User;
import job.search.kg.entity.VacancyBoost;
import job.search.kg.repo.PaymentRepository;
import job.search.kg.repo.PointsTransactionRepository;
import job.search.kg.repo.ResumeBoostRepository;
import job.search.kg.repo.VacancyBoostRepository;
import job.search.kg.service.pro.ProNotifications;
import job.search.kg.service.pro.ProPlans;
import job.search.kg.service.user.BoostService;
import job.search.kg.service.user.BotPointsService;
import job.search.kg.service.user.BotReferralService;
import job.search.kg.service.user.BotSubscriptionService;
import job.search.kg.util.AfterCommit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * Единственное место, где платёж становится SUCCESS и выдаётся то, за что заплатили.
 *
 * Идемпотентность: платёж читается под блокировкой (SELECT … FOR UPDATE), эффекты применяются
 * только при переходе в SUCCESS. Повторный или параллельный webhook дождётся блокировки, увидит
 * SUCCESS и ничего не сделает. Вторая линия защиты — уникальный индекс на (type, related_id)
 * для бонусных и реферальных баллов.
 *
 * Атомарность: статус платежа, подписка, бонус, реферальная награда и записи истории — в одной
 * транзакции. Если что-то упало, откатывается всё, webhook получает 500 и Finik повторит его.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentFulfillmentService {

    public enum Outcome {
        ACTIVATED,          // только что подтверждён и выдан
        ALREADY_PROCESSED,  // повтор: уже SUCCESS
        NOT_FOUND,
        AMOUNT_MISMATCH,
        MARKED_FAILED,
        IGNORED,            // неуспешный статус пришёл для уже оплаченного платежа
        REFUNDED,           // возврат проведён: бонусы списаны, срок PRO уменьшен
        ALREADY_REFUNDED,
        NOT_REFUNDABLE      // возвращать можно только оплаченный (SUCCESS) платёж
    }

    public record RefundResult(Outcome outcome, int bonusClawedBack, int referralClawedBack, int shortfall,
                               LocalDateTime subscriptionEndDate) {
    }

    private final PaymentRepository paymentRepository;
    private final BotSubscriptionService subscriptionService;
    private final BotPointsService pointsService;
    private final BotReferralService referralService;
    private final PointsTransactionRepository pointsTransactionRepository;
    private final BoostService boostService;
    private final VacancyBoostRepository vacancyBoostRepository;
    private final ResumeBoostRepository resumeBoostRepository;
    private final ProNotifications notifications;

    /**
     * Подтверждение успешной оплаты доверенным источником (webhook Finik с проверенной подписью).
     *
     * @param paidAmount сумма из уведомления; если не совпадает с суммой счёта — ничего не выдаём
     */
    @Transactional
    public Outcome confirmPaid(String paymentId, String transactionId, String receiptNumber, BigDecimal paidAmount) {
        Payment payment = paymentRepository.findByPaymentIdForUpdate(paymentId).orElse(null);
        if (payment == null) {
            log.error("confirmPaid: payment not found paymentId={}", paymentId);
            return Outcome.NOT_FOUND;
        }
        if (payment.getStatus() == Payment.PaymentStatus.SUCCESS || payment.getStatus() == Payment.PaymentStatus.REFUNDED) {
            // REFUNDED: повторный SUCCESS-webhook после возврата не должен снова выдать PRO и бонусы
            log.warn("confirmPaid: duplicate confirmation ignored paymentId={}, status={}, transactionId={}",
                    paymentId, payment.getStatus(), transactionId);
            return Outcome.ALREADY_PROCESSED;
        }
        if (paidAmount != null && paidAmount.compareTo(payment.getAmount()) != 0) {
            log.error("confirmPaid: amount mismatch paymentId={}, expected={}, paid={}", paymentId, payment.getAmount(), paidAmount);
            payment.setStatus(Payment.PaymentStatus.FAILED);
            payment.setFailureReason("AMOUNT_MISMATCH: paid " + paidAmount + ", expected " + payment.getAmount());
            setTransaction(payment, transactionId, receiptNumber);
            paymentRepository.save(payment);
            return Outcome.AMOUNT_MISMATCH;
        }

        // EXPIRED/FAILED тоже переводим: деньги пришли позже 30 минут — пользователь должен получить PRO
        payment.setStatus(Payment.PaymentStatus.SUCCESS);
        payment.setCompletedAt(LocalDateTime.now());
        payment.setFailureReason(null);
        setTransaction(payment, transactionId, receiptNumber);

        if (payment.getPlanType() != null) {
            fulfillSubscription(payment);
        } else {
            fulfillBoost(payment);
        }
        paymentRepository.save(payment);
        log.info("Payment confirmed: paymentId={}, user={}, plan={}, amount={}",
                paymentId, payment.getUser().getTelegramId(), payment.getPlanType(), payment.getAmount());
        return Outcome.ACTIVATED;
    }

    /** Неуспешная/отменённая оплата. Уже оплаченный платёж и действующую подписку не трогаем. */
    @Transactional
    public Outcome markFailed(String paymentId, String transactionId, String providerStatus) {
        Payment payment = paymentRepository.findByPaymentIdForUpdate(paymentId).orElse(null);
        if (payment == null) return Outcome.NOT_FOUND;
        if (payment.getStatus() == Payment.PaymentStatus.SUCCESS || payment.getStatus() == Payment.PaymentStatus.REFUNDED) {
            log.warn("markFailed ignored: payment {} already SUCCESS (provider status {})", paymentId, providerStatus);
            return Outcome.IGNORED;
        }
        boolean canceled = providerStatus != null && providerStatus.toUpperCase().startsWith("CANCEL");
        payment.setStatus(canceled ? Payment.PaymentStatus.CANCELED : Payment.PaymentStatus.FAILED);
        payment.setFailureReason("PROVIDER_STATUS: " + providerStatus);
        if (transactionId != null && payment.getTransactionId() == null) payment.setTransactionId(transactionId);
        paymentRepository.save(payment);
        return Outcome.MARKED_FAILED;
    }

    /**
     * Возврат платежа (деньги вернули через кабинет Finik или пришёл webhook REFUNDED).
     * В одной транзакции: платёж → REFUNDED, бонус покупателя списывается (сначала подарочные, потом выводимые),
     * 10% пригласившего списываются (сначала выводимые, потом подарочные), срок PRO уменьшается на оплаченные дни.
     * Если баллов уже не хватает (потрачены / выведены) — списываем сколько есть, недостачу сохраняем в платеже.
     * Повторный вызов ничего не делает.
     */
    @Transactional
    public RefundResult refund(String paymentId, String reason, String actor) {
        Payment payment = paymentRepository.findByPaymentIdForUpdate(paymentId).orElse(null);
        if (payment == null) return new RefundResult(Outcome.NOT_FOUND, 0, 0, 0, null);
        if (payment.getStatus() == Payment.PaymentStatus.REFUNDED) {
            return new RefundResult(Outcome.ALREADY_REFUNDED, 0, 0, 0, payment.getSubscriptionEndDate());
        }
        if (payment.getStatus() != Payment.PaymentStatus.SUCCESS) {
            return new RefundResult(Outcome.NOT_REFUNDABLE, 0, 0, 0, null);
        }

        String desc = "Возврат платежа " + payment.getPaymentId();
        int shortfall = 0;
        int bonusTaken = 0;
        int referralTaken = 0;

        PointsTransaction bonus = pointsTransactionRepository
                .findFirstByTypeAndRelatedId(PointsTransaction.TransactionType.PRO_BONUS, payment.getId()).orElse(null);
        if (bonus != null) {
            int left = pointsService.clawback(bonus.getUser().getId(), bonus.getAmount(), desc + ": бонус за покупку PRO",
                    payment.getId(), PointsTransaction.Wallet.GIFT, PointsTransaction.Wallet.CASH);
            bonusTaken = bonus.getAmount() - left;
            shortfall += left;
        }

        PointsTransaction referral = pointsTransactionRepository
                .findFirstByTypeAndRelatedId(PointsTransaction.TransactionType.REFERRAL_PRO, payment.getId()).orElse(null);
        if (referral != null) {
            int left = pointsService.clawback(referral.getUser().getId(), referral.getAmount(), desc + ": реферальные 10%",
                    payment.getId(), PointsTransaction.Wallet.CASH, PointsTransaction.Wallet.GIFT);
            referralTaken = referral.getAmount() - left;
            shortfall += left;
        }

        LocalDateTime end = null;
        if (payment.getPlanType() != null) {
            end = subscriptionService.shorten(payment.getSubscriptionId(), ProPlans.days(payment.getPlanType()));
        }

        payment.setStatus(Payment.PaymentStatus.REFUNDED);
        payment.setRefundedAt(LocalDateTime.now());
        payment.setRefundReason(reason);
        payment.setRefundedBy(actor);
        payment.setClawbackShortfall(shortfall);
        paymentRepository.save(payment);

        log.warn("Payment refunded: paymentId={}, by={}, bonusClawback={}, referralClawback={}, shortfall={}, reason={}",
                paymentId, actor, bonusTaken, referralTaken, shortfall, reason);
        return new RefundResult(Outcome.REFUNDED, bonusTaken, referralTaken, shortfall, end);
    }

    private void fulfillSubscription(Payment payment) {
        User user = payment.getUser();
        Subscription.PlanType plan = payment.getPlanType();

        // Срок — от момента подтверждения оплаты, при действующем PRO добавляется к остатку
        BotSubscriptionService.Activation activation = subscriptionService.extend(
                user, plan, ProPlans.days(plan), Subscription.Source.PAYMENT, payment.getPaymentId(), null);

        payment.setSubscriptionId(activation.subscription().getId());
        payment.setSubscriptionEndDate(activation.endDateAfter());
        payment.setIsRenewal(activation.renewal());

        int bonus = ProPlans.bonusPoints(plan);
        if (bonus > 0 && !pointsTransactionRepository.existsByTypeAndRelatedId(
                PointsTransaction.TransactionType.PRO_BONUS, payment.getId())) {
            pointsService.addPoints(
                    user.getTelegramId(),
                    bonus,
                    PointsTransaction.TransactionType.PRO_BONUS,
                    String.format("Покупка WORK KG PRO · %s · платёж %s", ProPlans.title(plan), payment.getPaymentId()),
                    payment.getId()
            );
            payment.setBonusPoints(bonus);
        } else {
            payment.setBonusPoints(0);
        }

        payment.setReferralPoints(referralService.rewardForPurchase(user, payment));

        Long tg = user.getTelegramId();
        User.Language lang = user.getLanguage();
        boolean renewal = activation.renewal();
        LocalDateTime end = activation.endDateAfter();
        int bonusPoints = payment.getBonusPoints();
        AfterCommit.run(() -> notifications.sendActivated(tg, lang, plan, end, bonusPoints, renewal));
    }

    private void fulfillBoost(Payment payment) {
        VacancyBoost vacancyBoost = vacancyBoostRepository.findByPaymentId(payment.getPaymentId()).orElse(null);
        if (vacancyBoost != null) {
            boostService.deactivateOldVacancyBoosts(vacancyBoost.getId());
            vacancyBoost.setIsActive(true);
            vacancyBoostRepository.save(vacancyBoost);
            return;
        }
        ResumeBoost resumeBoost = resumeBoostRepository.findByPaymentId(payment.getPaymentId()).orElse(null);
        if (resumeBoost != null) {
            boostService.deactivateOldResumeBoosts(resumeBoost.getId());
            resumeBoost.setIsActive(true);
            resumeBoostRepository.save(resumeBoost);
        }
    }

    private void setTransaction(Payment payment, String transactionId, String receiptNumber) {
        if (transactionId != null) payment.setTransactionId(transactionId);
        if (receiptNumber != null) payment.setReceiptNumber(receiptNumber);
    }
}
