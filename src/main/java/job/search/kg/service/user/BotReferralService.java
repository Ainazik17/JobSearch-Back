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
 * За регистрацию друга: пригласившему +20, новичку +50 — подарочные баллы, на карту не выводятся (50 баллов = поднятие в топ).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BotReferralService {

    static final int NEW_USER_BONUS = 50;
    /** Пригласившему за каждого нового пользователя, подарочные баллы */
    static final int REFERRER_BONUS = 20;
    /** Не «Приглашение друга»: так подписаны старые выводимые +100, они считаются в earnedPoints */
    static final String INVITE_DESCRIPTION = "Приглашён друг";
    /** 10% платятся с оплат приглашённого только в течение 12 месяцев с его первой покупки PRO */
    public static final int REFERRAL_WINDOW_MONTHS = 12;

    private final UserRepository userRepository;
    private final BotPointsService pointsService;
    private final TelegramService telegramService;
    private final PointsTransactionRepository transactionRepository;
    private final job.search.kg.repo.PaymentRepository paymentRepository;

    @org.springframework.beans.factory.annotation.Value("${bonus.referral.hold-days:14}")
    private int holdDays = 14;

    /**
     * Награда за регистрацию друга: один раз на новичка, повторный вызов ничего не начислит.
     * Пригласивший должен быть уже записан новичку (User.referrer) — иначе баллы можно было бы накрутить запросами.
     */
    @Transactional
    public void processReferral(Long referrerId, Long newUserId) {
        User referrer = userRepository.findByTelegramId(referrerId)
                .orElseThrow(() -> new ResourceNotFoundException("Реферер не найден"));

        // Блокировка новичка: два одновременных запроса не начислят дважды
        User newUser = userRepository.findByTelegramIdForUpdate(newUserId)
                .orElseThrow(() -> new ResourceNotFoundException("Новый пользователь не найден"));

        if (newUser.getReferrer() == null || !newUser.getReferrer().getId().equals(referrer.getId())) {
            log.warn("Referral ignored: {} is not the referrer of {}", referrerId, newUserId);
            return;
        }
        if (transactionRepository.existsByTypeAndRelatedId(PointsTransaction.TransactionType.REFERRAL, newUser.getId())) {
            log.info("Referral already rewarded for user {}", newUserId);
            return;
        }

        // Бонус новому пользователю
        pointsService.addPoints(
                newUserId,
                NEW_USER_BONUS,
                PointsTransaction.TransactionType.REFERRAL,
                "Регистрация по реферальной ссылке",
                newUser.getId()
        );

        String skip = accountSkipReason(newUser, referrer);
        if (skip != null) {
            log.info("Invite reward skipped: referrer={}, newUser={}, reason={}", referrerId, newUserId, skip);
            return;
        }
        pointsService.addPoints(
                referrerId,
                REFERRER_BONUS,
                PointsTransaction.TransactionType.REFERRAL,
                INVITE_DESCRIPTION,
                newUser.getId()
        );

        String msg = getFriendJoinedMessage(referrer.getLanguage(), newUser.getFirstName());
        AfterCommit.run(() -> telegramService.sendMessage(referrerId, msg));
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
        String account = accountSkipReason(buyer, referrer);
        if (account != null) return account;
        LocalDateTime paidAt = payment.getCompletedAt() != null ? payment.getCompletedAt() : LocalDateTime.now();
        LocalDateTime first = paymentRepository.findFirstProPaymentAt(buyer);
        if (first == null) first = paidAt;
        if (paidAt.isAfter(first.plusMonths(REFERRAL_WINDOW_MONTHS))) return "WINDOW_EXPIRED";
        return null;
    }

    /** Общие для регистрации и оплаты причины не награждать пригласившего */
    private static String accountSkipReason(User friend, User referrer) {
        if (referrer.getId().equals(friend.getId())) return "SELF_REFERRAL";
        // Взаимное приглашение A ↔ B — типичная накрутка
        if (referrer.getReferrer() != null && referrer.getReferrer().getId().equals(friend.getId())) return "CIRCULAR_REFERRAL";
        if (Boolean.TRUE.equals(referrer.getIsBanned())) return "REFERRER_BANNED";
        if (Boolean.TRUE.equals(referrer.getReferralBlocked())) return "REFERRER_BLOCKED";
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
        response.setRewardPerReferral(REFERRER_BONUS);
        response.setBoostCost(BoostService.BOOST_COST_POINTS);
        response.setRewardPercent(ProPlans.REFERRAL_SHARE.movePointRight(2).intValue());
        response.setRewardMonths(REFERRAL_WINDOW_MONTHS);
        // Выводимое, заработанное на приглашениях: старые +100 за регистрацию и 10% с оплат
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

    private static String getFriendJoinedMessage(User.Language language, String friendName) {
        String name = friendName == null ? "" : friendName.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
        return switch (language == null ? User.Language.RU : language) {
            case RU -> String.format(
                    "🎉 Ваш друг %s присоединился к WORK KG!\n\n+%d баллов вам. " +
                    "За %d баллов можно поднять резюме или вакансию в топ на 24 часа — раздел «Сделки».",
                    name, REFERRER_BONUS, BoostService.BOOST_COST_POINTS);
            case KY -> String.format(
                    "🎉 Досуңуз %s WORK KG'ге кошулду!\n\nСизге +%d упай. " +
                    "%d упайга резюмеңизди же вакансияңызды 24 саатка топко көтөрсөңүз болот — «Сделки» бөлүмү.",
                    name, REFERRER_BONUS, BoostService.BOOST_COST_POINTS);
            case EN -> String.format(
                    "🎉 Your friend %s joined WORK KG!\n\n+%d points for you. " +
                    "%d points lift your resume or vacancy to the top for 24 hours — see the «Сделки» tab.",
                    name, REFERRER_BONUS, BoostService.BOOST_COST_POINTS);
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
