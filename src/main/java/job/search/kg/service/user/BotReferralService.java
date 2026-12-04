package job.search.kg.service.user;

import job.search.kg.dto.response.user.ReferralInfoResponse;
import job.search.kg.entity.Payment;
import job.search.kg.entity.PointsTransaction;
import job.search.kg.entity.User;
import job.search.kg.repo.PointsTransactionRepository;
import job.search.kg.service.pro.ProPlans;
import job.search.kg.telegram.TelegramService;
import job.search.kg.exceptions.ResourceNotFoundException;
import job.search.kg.repo.UserRepository;
import job.search.kg.util.AfterCommit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Рефералка: пригласивший получает 10% от каждой оплаты PRO приглашённым в первые 12 месяцев после его первой покупки (баллами, 100 баллов = 10 сом).
 * За саму регистрацию друга пригласивший ничего не получает — только новичок +50 баллов.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BotReferralService {

    static final int NEW_USER_BONUS = 50;
    /** 10% платятся с оплат приглашённого только в течение 12 месяцев с его первой покупки PRO */
    public static final int REFERRAL_WINDOW_MONTHS = 12;

    private final UserRepository userRepository;
    private final BotPointsService pointsService;
    private final TelegramService telegramService;
    private final PointsTransactionRepository transactionRepository;
    private final job.search.kg.repo.PaymentRepository paymentRepository;

    @org.springframework.beans.factory.annotation.Value("${bonus.referral.hold-days:14}")
    private int holdDays = 14;

    @Transactional
    public void processReferral(Long referrerId, Long newUserId) {
        User referrer = userRepository.findByTelegramId(referrerId)
                .orElseThrow(() -> new ResourceNotFoundException("Реферер не найден"));

        User newUser = userRepository.findByTelegramId(newUserId)
                .orElseThrow(() -> new ResourceNotFoundException("Новый пользователь не найден"));

        // Бонус новому пользователю
        pointsService.addPoints(
                newUserId,
                NEW_USER_BONUS,
                PointsTransaction.TransactionType.REFERRAL,
                "Регистрация по реферальной ссылке"
        );

        telegramService.sendMessage(referrerId, getFriendJoinedMessage(referrer.getLanguage(), newUser.getFirstName()));
    }

    /**
     * 10% пригласившему с подтверждённой оплаты PRO. Вызывается внутри транзакции подтверждения платежа;
     * повторный вызов для того же платежа ничего не начислит (проверка + уникальный индекс).
     *
     * @return начислено баллов (0 — нет пригласившего, он заблокирован или уже начислено)
     */
    @Transactional
    public int rewardForPurchase(User buyer, Payment payment) {
        User referrer = buyer.getReferrer();
        String skip = skipReason(buyer, referrer, payment);
        if (skip != null) {
            if (referrer != null) log.info("Referral reward skipped: referrer={}, buyer={}, payment={}, reason={}",
                    referrer.getTelegramId(), buyer.getTelegramId(), payment.getPaymentId(), skip);
            return 0;
        }
        if (transactionRepository.existsByTypeAndRelatedId(PointsTransaction.TransactionType.REFERRAL_PRO, payment.getId())) {
            log.warn("Referral reward already paid for payment {}", payment.getPaymentId());
            return 0;
        }
        int points = ProPlans.referralPoints(payment.getAmount());
        if (points <= 0) return 0;

        userRepository.findByIdForUpdate(referrer.getId());
        String planTitle = payment.getPlanType() != null ? ProPlans.title(payment.getPlanType()) : "";
        pointsService.addPoints(
                referrer.getTelegramId(),
                points,
                PointsTransaction.TransactionType.REFERRAL_PRO,
                String.format("10%% с покупки WORK KG PRO другом · %s · платёж %s", planTitle, payment.getPaymentId()),
                payment.getId()
        );

        Long referrerTg = referrer.getTelegramId();
        String msg = getPurchaseRewardMessage(referrer.getLanguage(), buyer.getFirstName(), points);
        AfterCommit.run(() -> telegramService.sendMessage(referrerTg, msg));
        log.info("Referral reward: referrer={}, buyer={}, payment={}, points={}",
                referrerTg, buyer.getTelegramId(), payment.getPaymentId(), points);
        return points;
    }

    /** Почему за этот платёж 10% не положены (null — положены) */
    String skipReason(User buyer, User referrer, Payment payment) {
        if (referrer == null) return "NO_REFERRER";
        if (referrer.getId().equals(buyer.getId())) return "SELF_REFERRAL";
        // Взаимное приглашение A ↔ B — типичная накрутка
        if (referrer.getReferrer() != null && referrer.getReferrer().getId().equals(buyer.getId())) return "CIRCULAR_REFERRAL";
        if (Boolean.TRUE.equals(referrer.getIsBanned())) return "REFERRER_BANNED";
        if (Boolean.TRUE.equals(referrer.getReferralBlocked())) return "REFERRER_BLOCKED";
        LocalDateTime paidAt = payment.getCompletedAt() != null ? payment.getCompletedAt() : LocalDateTime.now();
        LocalDateTime first = paymentRepository.findFirstProPaymentAt(buyer);
        if (first == null) first = paidAt;
        if (paidAt.isAfter(first.plusMonths(REFERRAL_WINDOW_MONTHS))) return "WINDOW_EXPIRED";
        return null;
    }

    @Transactional(readOnly = true)
    public ReferralInfoResponse getReferralInfo(Long telegramId) {
        User user = userRepository.findByTelegramId(telegramId)
                .orElseThrow(() -> new ResourceNotFoundException("Пользователь не найден"));

        String referralLink = "https://t.me/Workkg_bot?start=" + user.getReferralCode();

        ReferralInfoResponse response = new ReferralInfoResponse();
        response.setReferralCode(user.getReferralCode());
        response.setReferralLink(referralLink);
        response.setReferralsCount(userRepository.countByReferrer(user).intValue());
        response.setPayingReferralsCount((int) userRepository.countPayingReferrals(user));
        // За регистрацию больше не платим: награда — процент с оплат
        response.setRewardPerReferral(0);
        response.setRewardPercent(ProPlans.REFERRAL_SHARE.movePointRight(2).intValue());
        response.setRewardMonths(REFERRAL_WINDOW_MONTHS);
        // Всё, что заработано на приглашениях: старые +100 за регистрацию и 10% с оплат
        response.setEarnedPoints(transactionRepository.sumByUserAndTypes(user,
                List.of(PointsTransaction.TransactionType.REFERRAL_PRO)) + legacyRegistrationRewards(user));
        response.setExamples(ProPlans.forSale().stream()
                .map(p -> new ReferralInfoResponse.Example(p.type(), ProPlans.title(p.type()), p.price(),
                        ProPlans.referralPoints(java.math.BigDecimal.valueOf(p.price()))))
                .toList());

        return response;
    }

    /** Старые начисления «Приглашение друга» (+100) до перехода на процент с оплат */
    private int legacyRegistrationRewards(User user) {
        return transactionRepository.findByUserOrderByCreatedAtDesc(user).stream()
                .filter(t -> t.getType() == PointsTransaction.TransactionType.REFERRAL)
                .filter(t -> "Приглашение друга".equals(t.getDescription()))
                .mapToInt(PointsTransaction::getAmount)
                .sum();
    }

    private String getFriendJoinedMessage(User.Language language, String friendName) {
        return switch (language) {
            case RU -> String.format(
                    "🎉 Ваш друг %s присоединился к WORK KG!\n\n" +
                    "Когда он оформит WORK KG PRO, вы будете получать 10%% от каждой его оплаты в течение 12 месяцев.",
                    friendName);
            case KY -> String.format(
                    "🎉 Досуңуз %s WORK KG'ге кошулду!\n\n" +
                    "Ал WORK KG PRO сатып алганда, 12 ай бою ар бир төлөмүнүн 10%% сизге түшөт.",
                    friendName);
            case EN -> String.format(
                    "🎉 Your friend %s joined WORK KG!\n\n" +
                    "When they buy WORK KG PRO, you get 10%% of every payment they make for 12 months.",
                    friendName);
        };
    }

    private String getPurchaseRewardMessage(User.Language language, String friendName, int points) {
        int som = points / ProPlans.POINTS_PER_SOM;
        return switch (language) {
            case RU -> String.format(
                    "💸 Ваш друг %s оформил WORK KG PRO!\n\n+%d баллов (≈ %d сом) — 10%% от его оплаты.\n" +
                    "Баллы можно будет вывести на карту через %d дн.",
                    friendName, points, som, holdDays());
            case KY -> String.format(
                    "💸 Досуңуз %s WORK KG PRO сатып алды!\n\n+%d упай (≈ %d сом) — төлөмүнүн 10%%.\n" +
                    "Упайларды %d күндөн кийин картага чыгарсаңыз болот.",
                    friendName, points, som, holdDays());
            case EN -> String.format(
                    "💸 Your friend %s bought WORK KG PRO!\n\n+%d points (≈ %d som) — 10%% of their payment.\n" +
                    "You can withdraw them to a card in %d days.",
                    friendName, points, som, holdDays());
        };
    }

    // ---------- Настройки (раздел «Настройки» админки; без них — значения из конфигурации) ----------

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private job.search.kg.service.settings.AppSettings appSettings;

    private int holdDays() {
        return appSettings == null ? holdDays : appSettings.getInt("bonus.referral.hold-days");
    }
}
