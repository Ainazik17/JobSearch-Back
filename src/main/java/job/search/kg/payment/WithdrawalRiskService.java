package job.search.kg.payment;

import job.search.kg.entity.User;
import job.search.kg.repo.UserRepository;
import job.search.kg.repo.WithdrawalRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Решает, можно ли отправить вывод в банк сразу или нужна ручная проверка администратором.
 * Пустой список — отправляем сразу. Иначе вывод создаётся в статусе REVIEW с этими причинами.
 */
@Service
@RequiredArgsConstructor
public class WithdrawalRiskService {

    private final WithdrawalRepository withdrawalRepository;
    private final UserRepository userRepository;

    /** Крупная выплата: от этой суммы в сомах — всегда проверка */
    @Value("${bonus.withdraw.review-amount-som:500}")
    private int reviewAmountSom = 500;

    /** Аккаунт моложе N дней */
    @Value("${bonus.withdraw.new-account-days:7}")
    private int newAccountDays = 7;

    /** Больше N выводов за 24 часа */
    @Value("${bonus.withdraw.max-per-day:2}")
    private int maxPerDay = 2;

    /** N и больше оплат PRO приглашёнными за 24 часа */
    @Value("${bonus.withdraw.referral-burst:5}")
    private int referralBurst = 5;

    public List<String> reviewReasons(User user, BigDecimal amountSom, String recipientPhone) {
        List<String> reasons = new ArrayList<>();
        LocalDateTime dayAgo = LocalDateTime.now().minusHours(24);

        if (amountSom.compareTo(BigDecimal.valueOf(reviewAmountSom())) >= 0) {
            reasons.add("Крупная выплата: от " + reviewAmountSom() + " сом");
        }
        if (Boolean.TRUE.equals(user.getReferralBlocked())) {
            reasons.add("Реферальные начисления пользователя заблокированы");
        }
        if (user.getCreatedAt() != null && user.getCreatedAt().isAfter(LocalDateTime.now().minusDays(newAccountDays()))) {
            reasons.add("Аккаунт моложе " + newAccountDays() + " дней");
        }
        if (withdrawalRepository.countRecentByUser(user, dayAgo) >= maxPerDay()) {
            reasons.add("Больше " + maxPerDay() + " выводов за 24 часа");
        }
        if (recipientPhone != null) {
            long others = withdrawalRepository.countOtherUsersWithPhone(WithdrawalService.formatPhoneNumber(recipientPhone), user);
            if (others > 0) reasons.add("Номер получателя уже использовали другие аккаунты: " + others);
        }
        if (userRepository.countReferralPaymentsSince(user, dayAgo) >= referralBurst()) {
            reasons.add("Резкий рост оплат приглашёнными: " + referralBurst() + "+ за 24 часа");
        }
        return reasons;
    }

    // ---------- Настройки (раздел «Настройки» админки; без них — значения из конфигурации) ----------

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private job.search.kg.service.settings.AppSettings appSettings;

    private int reviewAmountSom() {
        return appSettings == null ? reviewAmountSom : appSettings.getInt("bonus.withdraw.review-amount-som");
    }

    private int newAccountDays() {
        return appSettings == null ? newAccountDays : appSettings.getInt("bonus.withdraw.new-account-days");
    }

    private int maxPerDay() {
        return appSettings == null ? maxPerDay : appSettings.getInt("bonus.withdraw.max-per-day");
    }

    private int referralBurst() {
        return appSettings == null ? referralBurst : appSettings.getInt("bonus.withdraw.referral-burst");
    }
}
