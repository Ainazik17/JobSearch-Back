package job.search.kg.service.admin;

import job.search.kg.dto.response.admin.bonus.AdminBonusDtos.*;
import job.search.kg.entity.Payment;
import job.search.kg.entity.PointsTransaction;
import job.search.kg.entity.PointsTransaction.TransactionType;
import job.search.kg.entity.PointsTransaction.Wallet;
import job.search.kg.entity.User;
import job.search.kg.entity.Withdrawal;
import job.search.kg.exceptions.ResourceNotFoundException;
import job.search.kg.payment.PaymentFulfillmentService;
import job.search.kg.payment.WithdrawalService;
import job.search.kg.repo.PaymentRepository;
import job.search.kg.repo.PointsTransactionRepository;
import job.search.kg.repo.UserRepository;
import job.search.kg.repo.WithdrawalRepository;
import job.search.kg.service.pro.ProPlans;
import job.search.kg.service.user.BotPointsService;
import job.search.kg.telegram.TelegramService;
import job.search.kg.util.AfterCommit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.*;

/**
 * Контроль бонусной системы: финансовая статистика, проверка выводов, возвраты платежей, блокировка рефералки.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminBonusService {

    private static final int PPS = ProPlans.POINTS_PER_SOM;
    private static final Set<TransactionType> INTERNAL_SPEND = EnumSet.of(TransactionType.BOOST, TransactionType.SUBSCRIPTION,
            TransactionType.SEARCH_ACCESS);

    private final PaymentRepository paymentRepository;
    private final PointsTransactionRepository transactionRepository;
    private final WithdrawalRepository withdrawalRepository;
    private final UserRepository userRepository;
    private final PaymentFulfillmentService fulfillmentService;
    private final WithdrawalService withdrawalService;
    private final BotPointsService pointsService;
    private final TelegramService telegramService;
    private final PlatformTransactionManager transactionManager;

    @Value("${bonus.referral.hold-days:14}")
    private int holdDays = 14;

    // ---------- Финансы ----------

    @Transactional(readOnly = true)
    public Finance finance(LocalDateTime from, LocalDateTime to) {
        LocalDateTime f = from != null ? from : LocalDateTime.of(2000, 1, 1, 0, 0);
        LocalDateTime t = to != null ? to : LocalDateTime.now().plusMinutes(1);

        // Выручка, продления, реферальные продажи, возвраты (по платежам PRO, созданным в периоде)
        List<Payment> payments = paymentRepository.findSubscriptionPaymentsBetween(f, t);
        List<Payment> paid = payments.stream().filter(p -> p.getStatus() == Payment.PaymentStatus.SUCCESS).toList();
        List<Payment> refunded = payments.stream().filter(p -> p.getStatus() == Payment.PaymentStatus.REFUNDED).toList();
        BigDecimal revenue = sum(paid);
        List<Payment> renewals = paid.stream().filter(p -> Boolean.TRUE.equals(p.getIsRenewal())).toList();
        List<Payment> referralSales = paid.stream().filter(p -> p.getReferralPoints() != null && p.getReferralPoints() > 0).toList();
        long shortfall = refunded.stream().mapToLong(p -> p.getClawbackShortfall() == null ? 0 : p.getClawbackShortfall()).sum();

        // Журнал баллов за период: тип × кошелёк
        Map<TransactionType, Map<Wallet, long[]>> ledger = new EnumMap<>(TransactionType.class);
        List<LedgerRow> rows = new ArrayList<>();
        for (Object[] r : transactionRepository.sumByTypeAndWallet(f, t)) {
            TransactionType type = (TransactionType) r[0];
            Wallet wallet = (Wallet) r[1];
            long points = ((Number) r[2]).longValue();
            long count = ((Number) r[3]).longValue();
            ledger.computeIfAbsent(type, k -> new EnumMap<>(Wallet.class)).put(wallet, new long[]{points, count});
            rows.add(new LedgerRow(type.name(), wallet.name(), points, count, som(points)));
        }
        rows.sort(Comparator.comparing(LedgerRow::type).thenComparing(LedgerRow::wallet));

        long proBonus = pts(ledger, TransactionType.PRO_BONUS, null);
        long referral = pts(ledger, TransactionType.REFERRAL_PRO, null);
        long otherGift = 0;
        for (TransactionType type : EnumSet.of(TransactionType.REGISTRATION, TransactionType.REFERRAL, TransactionType.TASK,
                TransactionType.DEAL, TransactionType.ADMIN_GRANT)) {
            otherGift += Math.max(0, pts(ledger, type, Wallet.GIFT));
        }
        long clawback = -pts(ledger, TransactionType.CLAWBACK, null);
        long spentGift = 0, spentCash = 0;
        for (TransactionType type : INTERNAL_SPEND) {
            spentGift += -pts(ledger, type, Wallet.GIFT);
            spentCash += -pts(ledger, type, Wallet.CASH);
        }

        // Выводы
        Map<Withdrawal.WithdrawalStatus, Object[]> ws = new EnumMap<>(Withdrawal.WithdrawalStatus.class);
        for (Object[] r : withdrawalRepository.sumByStatus(f, t)) ws.put((Withdrawal.WithdrawalStatus) r[0], r);
        long inProgressCount = cnt(ws, Withdrawal.WithdrawalStatus.PENDING) + cnt(ws, Withdrawal.WithdrawalStatus.PROCESSING);
        BigDecimal inProgressSom = amt(ws, Withdrawal.WithdrawalStatus.PENDING).add(amt(ws, Withdrawal.WithdrawalStatus.PROCESSING));

        // Расходы
        BigDecimal referralCost = som(referral);
        BigDecimal proBonusNominal = som(proBonus);
        BigDecimal giftRedeemed = som(spentGift);

        // Обязательства на текущий момент
        Object[] b = userRepository.sumBalances().get(0);
        long cash = ((Number) b[0]).longValue();
        long gift = ((Number) b[1]).longValue();
        long usersWithCash = b[2] == null ? 0 : ((Number) b[2]).longValue();
        Long heldRaw = transactionRepository.sumAllReferralSince(LocalDateTime.now().minusDays(holdDays()));
        long held = Math.min(cash, heldRaw == null ? 0 : heldRaw);

        return new Finance(f, t, PPS,
                revenue, paid.size(),
                renewals.size(), sum(renewals),
                referralSales.size(), sum(referralSales),
                refunded.size(), sum(refunded), clawback, shortfall,
                proBonus, referral, otherGift,
                spentGift, spentCash,
                cnt(ws, Withdrawal.WithdrawalStatus.SUCCEEDED), amt(ws, Withdrawal.WithdrawalStatus.SUCCEEDED),
                inProgressCount, inProgressSom,
                cnt(ws, Withdrawal.WithdrawalStatus.REVIEW), amt(ws, Withdrawal.WithdrawalStatus.REVIEW),
                cnt(ws, Withdrawal.WithdrawalStatus.REJECTED), cnt(ws, Withdrawal.WithdrawalStatus.FAILED),
                referralCost, proBonusNominal, giftRedeemed,
                pct(referralCost, revenue), pct(proBonusNominal, revenue), pct(referralCost.add(proBonusNominal), revenue),
                cash, som(cash), held, som(held), gift, som(gift), usersWithCash,
                rows);
    }

    // ---------- Проверка выводов ----------

    @Transactional(readOnly = true)
    public Page<ReviewRow> withdrawals(Withdrawal.WithdrawalStatus status, Pageable pageable) {
        Page<Withdrawal> page = status != null
                ? withdrawalRepository.findByStatus(status, pageable)
                : withdrawalRepository.findAll(pageable);
        return page.map(AdminBonusService::row);
    }

    /** Одобрить вывод на проверке: отправляем в банк. Если банк отказал — баллы возвращаются. */
    public ReviewRow approve(Long id, String admin) {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        // 1. REVIEW → PENDING отдельной транзакцией: повторное нажатие не отправит деньги дважды
        tx.executeWithoutResult(s -> {
            Withdrawal w = withdrawalRepository.findByIdForUpdate(id)
                    .orElseThrow(() -> new ResourceNotFoundException("Вывод не найден"));
            if (w.getStatus() != Withdrawal.WithdrawalStatus.REVIEW) {
                throw new job.search.kg.exceptions.ConflictException("Вывод уже обработан: " + w.getStatus());
            }
            w.setStatus(Withdrawal.WithdrawalStatus.PENDING);
            w.setReviewedBy(admin);
            w.setReviewedAt(LocalDateTime.now());
            withdrawalRepository.save(w);
        });
        // 2. Отправка в банк (своя транзакция)
        Withdrawal sent = withdrawalService.sendReviewed(id);
        log.info("Withdrawal {} approved by {}, status={}", id, admin, sent.getStatus());
        // 3. Банк отказал — возвращаем баллы
        if (sent.getStatus() == Withdrawal.WithdrawalStatus.FAILED) {
            tx.executeWithoutResult(s -> {
                Withdrawal w = withdrawalRepository.findByIdForUpdate(id).orElseThrow();
                pointsService.refundWithdrawal(w, "Возврат баллов: банк отклонил вывод");
                notify(w.getUser(), "❌ Вывод " + w.getAmount() + " сом не выполнен банком. Баллы вернулись на баланс.");
            });
        }
        return tx.execute(s -> row(withdrawalRepository.findById(id).orElseThrow()));
    }

    /** Отклонить вывод на проверке: баллы возвращаются в выводимый кошелёк */
    @Transactional
    public ReviewRow reject(Long id, String reason, String admin) {
        Withdrawal w = withdrawalRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException("Вывод не найден"));
        if (w.getStatus() != Withdrawal.WithdrawalStatus.REVIEW) {
            throw new job.search.kg.exceptions.ConflictException("Вывод уже обработан: " + w.getStatus());
        }
        w.setStatus(Withdrawal.WithdrawalStatus.REJECTED);
        w.setReviewedBy(admin);
        w.setReviewedAt(LocalDateTime.now());
        w.setErrorMessage(reason);
        withdrawalRepository.save(w);
        pointsService.refundWithdrawal(w, "Вывод отклонён после проверки, баллы возвращены");
        notify(w.getUser(), "⚠️ Вывод " + w.getAmount() + " сом отклонён после проверки. Баллы вернулись на баланс."
                + (reason != null && !reason.isBlank() ? "\nПричина: " + reason : ""));
        log.warn("Withdrawal {} rejected by {}: {}", id, admin, reason);
        return row(w);
    }

    // ---------- Возврат платежа ----------

    public RefundResponse refund(String paymentId, String reason, String admin) {
        if (reason == null || reason.isBlank()) throw new IllegalArgumentException("Укажите причину возврата");
        PaymentFulfillmentService.RefundResult r = fulfillmentService.refund(paymentId, reason, admin);
        if (r.outcome() == PaymentFulfillmentService.Outcome.NOT_FOUND) throw new ResourceNotFoundException("Платёж не найден");
        if (r.outcome() == PaymentFulfillmentService.Outcome.NOT_REFUNDABLE) {
            throw new job.search.kg.exceptions.ConflictException("Вернуть можно только оплаченный платёж");
        }
        return new RefundResponse(r.outcome().name(), r.bonusClawedBack(), r.referralClawedBack(), r.shortfall(),
                r.subscriptionEndDate());
    }

    // ---------- Блокировка реферальных начислений ----------

    @Transactional
    public void setReferralBlocked(Long telegramId, boolean blocked, String reason, String admin) {
        User user = userRepository.findByTelegramIdForUpdate(telegramId)
                .orElseThrow(() -> new ResourceNotFoundException("Пользователь не найден"));
        if (blocked && (reason == null || reason.isBlank())) throw new IllegalArgumentException("Укажите причину");
        user.setReferralBlocked(blocked);
        user.setReferralBlockedReason(blocked ? reason + " (" + admin + ")" : null);
        userRepository.save(user);
        log.warn("Referral rewards {} for user {} by {}: {}", blocked ? "BLOCKED" : "unblocked", telegramId, admin, reason);
    }

    // ---------- helpers ----------

    private void notify(User user, String text) {
        Long tg = user.getTelegramId();
        AfterCommit.run(() -> telegramService.sendMessage(tg, text));
    }

    private static ReviewRow row(Withdrawal w) {
        User u = w.getUser();
        return new ReviewRow(w.getId(), u.getTelegramId(), u.getUsername(), u.getFirstName(),
                w.getAmount(), w.getPointsAmount(), w.getServiceName(), w.getRecipientPhone(), w.getRecipientName(),
                w.getStatus().name(), w.getReviewReasons(), w.getCreatedAt(),
                u.getBalance(), u.getGiftBalance(), u.getReferralBlocked(),
                w.getReviewedBy(), w.getReviewedAt(), w.getErrorMessage());
    }

    private static long pts(Map<TransactionType, Map<Wallet, long[]>> ledger, TransactionType type, Wallet wallet) {
        Map<Wallet, long[]> m = ledger.get(type);
        if (m == null) return 0;
        if (wallet != null) return m.containsKey(wallet) ? m.get(wallet)[0] : 0;
        return m.values().stream().mapToLong(v -> v[0]).sum();
    }

    private static long cnt(Map<Withdrawal.WithdrawalStatus, Object[]> m, Withdrawal.WithdrawalStatus s) {
        return m.containsKey(s) ? ((Number) m.get(s)[1]).longValue() : 0;
    }

    private static BigDecimal amt(Map<Withdrawal.WithdrawalStatus, Object[]> m, Withdrawal.WithdrawalStatus s) {
        return m.containsKey(s) ? new BigDecimal(m.get(s)[2].toString()) : BigDecimal.ZERO;
    }

    private static BigDecimal sum(List<Payment> list) {
        return list.stream().map(Payment::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static BigDecimal som(long points) {
        return BigDecimal.valueOf(points).divide(BigDecimal.valueOf(PPS), 2, RoundingMode.HALF_UP);
    }

    private static double pct(BigDecimal part, BigDecimal whole) {
        if (whole == null || whole.signum() == 0) return 0;
        return part.multiply(BigDecimal.valueOf(100)).divide(whole, 1, RoundingMode.HALF_UP).doubleValue();
    }

    // ---------- Настройки (раздел «Настройки» админки; без них — значения из конфигурации) ----------

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private job.search.kg.service.settings.AppSettings appSettings;

    private int holdDays() {
        return appSettings == null ? holdDays : appSettings.getInt("bonus.referral.hold-days");
    }
}
