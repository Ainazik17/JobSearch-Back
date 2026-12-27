package job.search.kg.service.user;

import job.search.kg.dto.response.payment.WithdrawalInfo;
import job.search.kg.dto.response.user.BalanceResponse;
import job.search.kg.entity.PointsTransaction;
import job.search.kg.entity.Subscription;
import job.search.kg.entity.User;
import job.search.kg.entity.Withdrawal;
import job.search.kg.entity.PointsTransaction.Wallet;
import job.search.kg.payment.WithdrawalService;
import job.search.kg.telegram.TelegramService;
import job.search.kg.exceptions.InsufficientBalanceException;
import job.search.kg.exceptions.ResourceNotFoundException;
import job.search.kg.repo.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Баллы пользователя. Два кошелька:
 *  - CASH (users.balance) — выводимые: реферальные 10% с оплат PRO друзьями и баланс до разделения кошельков;
 *  - GIFT (users.gift_balance) — подарочные: бонус за PRO, регистрация, задания и т.д. Только внутри WORK KG.
 * Внутренние покупки (поднятие, подписка за баллы) сначала тратят подарочные, потом выводимые.
 * Вывод на карту — только из CASH; это же закреплено ограничением в БД (WITHDRAWAL ⇒ wallet = CASH).
 * Реферальные баллы последних {@code holdDays()} дней на удержании: их нельзя вывести, пока возможен возврат платежа.
 */
@Service
@RequiredArgsConstructor
public class BotPointsService {

    // 100 баллов = 10 сом. Минимум на вывод 1000 баллов = 100 сом, максимум 1000 сом за раз.
    private static final int POINTS_PER_SOM = job.search.kg.service.pro.ProPlans.POINTS_PER_SOM;
    private static final int MIN_POINTS_FOR_WITHDRAWAL = 100 * POINTS_PER_SOM;
    private static final int MAX_WITHDRAWAL_SOMS = 1000;
    private final UserRepository userRepository;
    private final PointsTransactionRepository transactionRepository;
    private final TelegramService telegramService;
    private final BotSubscriptionService botSubscriptionService;
    private final WithdrawalService withdrawalService;
    private final job.search.kg.payment.WithdrawalRiskService withdrawalRiskService;
    private final org.springframework.transaction.PlatformTransactionManager transactionManager;

    @org.springframework.beans.factory.annotation.Value("${bonus.referral.hold-days:14}")
    private int holdDays = 14;

    @jakarta.persistence.PersistenceContext
    private jakarta.persistence.EntityManager entityManager;

    private static @NonNull BigDecimal getBigDecimal(Integer pointsAmount) {
        BigDecimal amountInSoms = BigDecimal.valueOf(pointsAmount)
                .divide(BigDecimal.valueOf(POINTS_PER_SOM), 2, RoundingMode.DOWN);

        if (amountInSoms.compareTo(BigDecimal.valueOf(MAX_WITHDRAWAL_SOMS)) > 0) {
            throw new IllegalArgumentException(
                    String.format("Максимум за один вывод — %d сом (%d баллов)",
                            MAX_WITHDRAWAL_SOMS,
                            MAX_WITHDRAWAL_SOMS * POINTS_PER_SOM)
            );
        }
        return amountInSoms;
    }

    @Transactional
    public void addPoints(Long telegramId, Integer amount, PointsTransaction.TransactionType type, String description) {
        addPoints(telegramId, amount, type, description, null);
    }

    /**
     * Начисление + запись в историю в одной транзакции. Кошелёк определяется типом
     * ({@link PointsTransaction#creditWalletFor}): выводимые — только реферальные 10% и возврат неудачного вывода.
     * relatedId — id платежа для PRO_BONUS / REFERRAL_PRO: уникальный индекс (type, related_id) не даст начислить дважды.
     */
    @Transactional
    public PointsTransaction addPoints(Long telegramId, Integer amount, PointsTransaction.TransactionType type,
                                       String description, Long relatedId) {
        return addPoints(telegramId, amount, type, description, relatedId, PointsTransaction.creditWalletFor(type));
    }

    @Transactional
    public PointsTransaction addPoints(Long telegramId, Integer amount, PointsTransaction.TransactionType type,
                                       String description, Long relatedId, Wallet wallet) {
        if (amount == null || amount <= 0) throw new IllegalArgumentException("Amount must be positive");
        User user = lockUser(telegramId);
        if (wallet == Wallet.GIFT) user.setGiftBalance(user.getGiftBalance() + amount);
        else user.setBalance(user.getBalance() + amount);
        userRepository.save(user);
        return transactionRepository.saveAndFlush(tx(user, amount, type, description, relatedId, wallet));
    }

    /**
     * Внутренняя покупка (поднятие объявления, подписка за баллы): сначала подарочные, затем выводимые.
     * Вывод на карту этим методом сделать нельзя.
     *
     * @return id последней записи истории
     */
    @Transactional
    public long deductPoints(Long telegramId, Integer amount, PointsTransaction.TransactionType type, String description) {
        if (type == PointsTransaction.TransactionType.WITHDRAWAL) {
            throw new IllegalArgumentException("Withdrawal must use withdrawPointsToMoney (cash wallet only)");
        }
        if (amount == null || amount <= 0) throw new IllegalArgumentException("Amount must be positive");
        User user = lockUser(telegramId);
        if (user.getGiftBalance() + user.getBalance() < amount) {
            throw new InsufficientBalanceException("Insufficient balance");
        }
        int fromGift = Math.min(user.getGiftBalance(), amount);
        int fromCash = amount - fromGift;
        user.setGiftBalance(user.getGiftBalance() - fromGift);
        user.setBalance(user.getBalance() - fromCash);
        userRepository.save(user);

        long lastId = 0;
        if (fromGift > 0) lastId = transactionRepository.save(tx(user, -fromGift, type, description, null, Wallet.GIFT)).getId();
        if (fromCash > 0) lastId = transactionRepository.save(tx(user, -fromCash, type, description, null, Wallet.CASH)).getId();
        return lastId;
    }

    /**
     * Списание при возврате платежа. Списывает сколько есть в указанном порядке кошельков, баланс в минус не уходит.
     *
     * @return сколько баллов списать не удалось (пользователь уже потратил или вывел)
     */
    @Transactional
    public int clawback(Long userId, int amount, String description, Long relatedId, Wallet... order) {
        if (amount <= 0) return 0;
        User user = fresh(userRepository.findByIdForUpdate(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found")));
        int left = amount;
        for (Wallet w : order) {
            int available = w == Wallet.GIFT ? user.getGiftBalance() : user.getBalance();
            int take = Math.min(available, left);
            if (take <= 0) continue;
            if (w == Wallet.GIFT) user.setGiftBalance(user.getGiftBalance() - take);
            else user.setBalance(user.getBalance() - take);
            transactionRepository.save(tx(user, -take, PointsTransaction.TransactionType.CLAWBACK, description, relatedId, w));
            left -= take;
        }
        userRepository.save(user);
        return left;
    }

    /** Возврат баллов за неудачный / отклонённый вывод — всегда в выводимый кошелёк, по текущему курсу из суммы в сомах. */
    @Transactional
    public void refundWithdrawal(Withdrawal withdrawal, String description) {
        int points = withdrawal.getPointsAmount() != null
                ? withdrawal.getPointsAmount()
                : withdrawal.getAmount().multiply(BigDecimal.valueOf(POINTS_PER_SOM)).intValue();
        addPoints(withdrawal.getUser().getTelegramId(), points, PointsTransaction.TransactionType.REFUND,
                description, withdrawal.getId(), Wallet.CASH);
    }

    @Transactional(readOnly = true)
    public BalanceResponse getBalance(Long telegramId) {
        User user = userRepository.findByTelegramId(telegramId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));

        List<PointsTransaction> transactions = transactionRepository.findByUserOrderByCreatedAtDesc(user);
        int held = heldReferralPoints(user);

        BalanceResponse response = new BalanceResponse();
        response.setBalance(user.getBalance() + user.getGiftBalance());
        response.setCashBalance(user.getBalance());
        response.setGiftBalance(user.getGiftBalance());
        response.setHeldPoints(held);
        response.setWithdrawablePoints(Math.max(0, user.getBalance() - held));
        response.setHoldDays(holdDays());
        response.setPointsPerSom(POINTS_PER_SOM);
        response.setTransactions(transactions);
        return response;
    }

    /** Хватает ли баллов на внутреннюю покупку (подарочные + выводимые) */
    @Transactional(readOnly = true)
    public boolean hasEnoughPoints(Long telegramId, Integer requiredAmount) {
        User user = userRepository.findByTelegramId(telegramId)
                .orElseThrow(() -> new RuntimeException("User not found"));
        return user.getBalance() + user.getGiftBalance() >= requiredAmount;
    }

    @Transactional
    public void purchaseSubscriptionWithPoints(Long telegramId, Subscription.PlanType subscriptionType) {
        // В бесплатном режиме тоже true — баллы за подписку не списываем
        if (botSubscriptionService.hasActiveSubscription(telegramId)) {
            throw new IllegalStateException("У вас уже есть активная подписка");
        }
        int requiredPoints = getSubscriptionPointsCost(subscriptionType);
        if (!hasEnoughPoints(telegramId, requiredPoints)) {
            throw new InsufficientBalanceException("Insufficient balance");
        }
        deductPoints(telegramId, requiredPoints, PointsTransaction.TransactionType.SUBSCRIPTION,
                "Покупка подписки: " + subscriptionType);

        botSubscriptionService.createSubscription(
                telegramId,
                subscriptionType,
                "POINTS_PAYMENT_" + System.currentTimeMillis()
        );
    }

    /**
     * Вывод выводимых (реферальных) баллов на карту. Подарочные баллы вывести нельзя.
     * 100 баллов = 10 сом; минимум 1000 баллов (100 сом), максимум 1000 сом за раз.
     * Подозрительные и крупные выводы не уходят в банк сразу, а ждут проверки администратором.
     */
    /**
     * Не @Transactional намеренно: списание фиксируется отдельной короткой транзакцией, затем создаётся вывод
     * (своя транзакция), затем при неудаче — возврат. Блокировка пользователя не держится во время запроса к банку
     * и не конфликтует с вставкой записи вывода.
     */
    public Withdrawal.WithdrawalStatus withdrawPointsToMoney(
            Long telegramId,
            Integer pointsAmount,
            String serviceId,
            String recipientPhone
    ) {
        if (pointsAmount == null || pointsAmount < MIN_POINTS_FOR_WITHDRAWAL) {
            throw new IllegalArgumentException(
                    String.format("Минимальная сумма вывода — %d баллов (%d сом)",
                            MIN_POINTS_FOR_WITHDRAWAL,
                            MIN_POINTS_FOR_WITHDRAWAL / POINTS_PER_SOM)
            );
        }
        BigDecimal amountInSoms = getBigDecimal(pointsAmount);
        TransactionTemplate txt = new TransactionTemplate(transactionManager);

        // 1. Проверки и списание только выводимого кошелька
        Debit debit = txt.execute(st -> {
            User user = lockUser(telegramId);
            int held = heldReferralPoints(user);
            int withdrawable = Math.max(0, user.getBalance() - held);
            if (pointsAmount > withdrawable) {
                if (user.getBalance() + user.getGiftBalance() >= pointsAmount && user.getGiftBalance() > 0) {
                    throw new InsufficientBalanceException(String.format(
                            "Вывести можно только реферальные баллы: доступно %d. Подарочные баллы (%d) тратятся только внутри WORK KG",
                            withdrawable, user.getGiftBalance()));
                }
                if (held > 0) {
                    throw new InsufficientBalanceException(String.format(
                            "Доступно к выводу %d баллов. Ещё %d реферальных баллов станут доступны в течение %d дней после оплаты друга",
                            withdrawable, held, holdDays()));
                }
                throw new InsufficientBalanceException("Недостаточно баллов для вывода средств");
            }
            user.setBalance(user.getBalance() - pointsAmount);
            userRepository.save(user);
            PointsTransaction t = transactionRepository.saveAndFlush(tx(user, -pointsAmount,
                    PointsTransaction.TransactionType.WITHDRAWAL,
                    String.format("Вывод %s сом на %s", amountInSoms, recipientPhone), null, Wallet.CASH));
            return new Debit(t.getId(), user.getLanguage(),
                    withdrawalRiskService.reviewReasons(user, amountInSoms, recipientPhone));
        });

        try {
            // 2. Создание вывода (своя транзакция); при reviewReasons — статус REVIEW, в банк не уходит
            var withdrawal = withdrawalService.createWithdrawal(
                    telegramId,
                    serviceId,
                    recipientPhone,
                    amountInSoms,
                    "Обмен баллов на деньги",
                    debit.transactionId(),
                    pointsAmount,
                    debit.reviewReasons()
            );
            if (withdrawal.getStatus() == Withdrawal.WithdrawalStatus.FAILED) {
                txt.executeWithoutResult(st -> refundWithdrawal(withdrawal, "Возврат баллов после неудачного вывода"));
                telegramService.sendMessage(telegramId, getWithdrawalFailedMessage(debit.language(), amountInSoms));
            } else if (withdrawal.getStatus() == Withdrawal.WithdrawalStatus.REVIEW) {
                telegramService.sendMessage(telegramId, getWithdrawalReviewMessage(debit.language(), amountInSoms));
            }
            return withdrawal.getStatus();
        } catch (Exception e) {
            // 3. Ошибка до создания записи вывода (неверный банк, получатель не найден и т.д.) — возвращаем баллы
            txt.executeWithoutResult(st -> addPoints(telegramId, pointsAmount, PointsTransaction.TransactionType.REFUND,
                    "Возврат баллов после неудачного вывода", null, Wallet.CASH));
            telegramService.sendMessage(telegramId, getWithdrawalFailedMessage(debit.language(), amountInSoms));
            return Withdrawal.WithdrawalStatus.FAILED;
        }
    }

    private record Debit(Long transactionId, User.Language language, List<String> reviewReasons) {
    }

    /** Информация о доступном выводе: только выводимые баллы за вычетом удержания */
    @Transactional(readOnly = true)
    public WithdrawalInfo getWithdrawalInfo(Long telegramId) {
        User user = userRepository.findByTelegramId(telegramId)
                .orElseThrow(() -> new ResourceNotFoundException("Пользователь не найден"));

        int held = heldReferralPoints(user);
        int withdrawable = Math.max(0, user.getBalance() - held);
        return WithdrawalInfo.builder()
                .currentPoints(withdrawable)
                .availableSoms(withdrawable / POINTS_PER_SOM)
                .minWithdrawalSoms(MIN_POINTS_FOR_WITHDRAWAL / POINTS_PER_SOM)
                .maxWithdrawalSoms(MAX_WITHDRAWAL_SOMS)
                .canWithdraw(withdrawable >= MIN_POINTS_FOR_WITHDRAWAL)
                .pointsPerSom(POINTS_PER_SOM)
                .cashBalance(user.getBalance())
                .giftBalance(user.getGiftBalance())
                .heldPoints(held)
                .holdDays(holdDays())
                .build();
    }

    /** Реферальные баллы, начисленные за последние holdDays() дней (но не больше выводимого баланса) */
    public int heldReferralPoints(User user) {
        if (holdDays() <= 0) return 0;
        Integer recent = transactionRepository.sumReferralSince(user, LocalDateTime.now().minusDays(holdDays()));
        return Math.max(0, Math.min(user.getBalance(), recent == null ? 0 : recent));
    }

    /**
     * Строка пользователя под блокировкой и со свежим балансом. Если пользователь уже был загружен в этой
     * транзакции до блокировки, Hibernate вернул бы старое значение баланса — поэтому перечитываем.
     */
    private User lockUser(Long telegramId) {
        User user = userRepository.findByTelegramIdForUpdate(telegramId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));
        return fresh(user);
    }

    private User fresh(User user) {
        entityManager.flush();
        entityManager.refresh(user, jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);
        return user;
    }

    private static PointsTransaction tx(User user, int amount, PointsTransaction.TransactionType type,
                                        String description, Long relatedId, Wallet wallet) {
        PointsTransaction t = new PointsTransaction();
        t.setUser(user);
        t.setAmount(amount);
        t.setType(type);
        t.setDescription(description);
        t.setRelatedId(relatedId);
        t.setWallet(wallet);
        return t;
    }

    private String getWithdrawalReviewMessage(User.Language language, BigDecimal amount) {
        return switch (language) {
            case RU -> String.format("🕒 <b>Вывод на проверке</b>\n\n💰 Сумма: <b>%.2f сом</b>\n\n" +
                    "Мы проверяем операцию. Обычно это занимает до 24 часов. Если вывод отклонят, баллы вернутся на баланс.", amount);
            case KY -> String.format("🕒 <b>Акча алуу текшерүүдө</b>\n\n💰 Сумма: <b>%.2f сом</b>\n\n" +
                    "Операцияны текшерип жатабыз, адатта 24 саатка чейин. Четке кагылса, упайлар балансыңызга кайтат.", amount);
            case EN -> String.format("🕒 <b>Withdrawal under review</b>\n\n💰 Amount: <b>%.2f som</b>\n\n" +
                    "We are checking this operation, usually within 24 hours. If it is rejected, the points will be returned.", amount);
        };
    }

    private int getSubscriptionPointsCost(Subscription.PlanType planType) {
        return switch (planType) {
            case THREE_DAYS -> 5000;      // 50 рефералов
            case ONE_WEEK -> 10000;       // 100 рефералов
            case ONE_MONTH -> 30000;      // 300 рефералов
            case THREE_MONTHS, SIX_MONTHS ->
                    throw new IllegalArgumentException(planType + " subscription not supported for points purchase");
        };
    }

    private String getWithdrawalFailedMessage(
            User.Language language,
            BigDecimal amount
    ) {
        return switch (language) {
            case RU -> String.format(
                    "❌ <b>Вывод средств не выполнен</b>\n\n" +
                            "💰 Сумма: <b>%.2f сом</b>\n\n" +
                            "К сожалению, не удалось завершить операцию.\n\n" +
                            "Попробуйте позже или свяжитесь с поддержкой.",
                    amount
            );
            case KY -> String.format(
                    "❌ <b>Акча алуу аткарылган жок</b>\n\n" +
                            "💰 Сумма: <b>%.2f сом</b>\n\n" +
                            "Тилекке каршы, операцияны аяктоо мүмкүн болгон жок.\n\n" +
                            "Кийинчерээк кайра аракет кылыңыз же колдоо кызматына кайрылыңыз.",
                    amount
            );
            case EN -> String.format(
                    "❌ <b>Withdrawal failed</b>\n\n" +
                            "💰 Amount: <b>%.2f som</b>\n\n" +
                            "Unfortunately, the operation could not be completed.\n\n" +
                            "Please try again later or contact support.",
                    amount
            );
        };
    }

    // ---------- Настройки (раздел «Настройки» админки; без них — значения из конфигурации) ----------

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private job.search.kg.service.settings.AppSettings appSettings;

    private int holdDays() {
        return appSettings == null ? holdDays : appSettings.getInt("bonus.referral.hold-days");
    }
}
