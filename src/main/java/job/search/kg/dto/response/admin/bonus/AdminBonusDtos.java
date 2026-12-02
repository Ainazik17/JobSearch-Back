package job.search.kg.dto.response.admin.bonus;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/** Финансы бонусной системы и проверка выводов (админка) */
public final class AdminBonusDtos {
    private AdminBonusDtos() {
    }

    /** Одна строка «тип операции × кошелёк» за период */
    public record LedgerRow(String type, String wallet, long points, long count, BigDecimal som) {
    }

    public record Finance(
            LocalDateTime from, LocalDateTime to, int pointsPerSom,
            // Выручка PRO
            BigDecimal revenueSom, long paidCount,
            long renewalsCount, BigDecimal renewalsSom,
            long referralSalesCount, BigDecimal referralSalesSom,
            long refundsCount, BigDecimal refundsSom, long clawbackPoints, long clawbackShortfallPoints,
            // Начисления
            long proBonusPoints, long referralPoints, long otherGiftPoints,
            // Траты внутри платформы
            long spentGiftPoints, long spentCashPoints,
            // Выводы
            long withdrawSucceededCount, BigDecimal withdrawSucceededSom,
            long withdrawInProgressCount, BigDecimal withdrawInProgressSom,
            long withdrawReviewCount, BigDecimal withdrawReviewSom,
            long withdrawRejectedCount, long withdrawFailedCount,
            // Расходы WORK KG на программы (в сомах)
            BigDecimal referralCostSom, BigDecimal proBonusNominalSom, BigDecimal giftRedeemedSom,
            double referralCostPct, double proBonusCostPct, double totalBonusCostPct,
            // Обязательства сейчас
            long cashBalancePoints, BigDecimal cashLiabilitySom,
            long heldReferralPoints, BigDecimal heldReferralSom,
            long giftBalancePoints, BigDecimal giftNominalSom,
            long usersWithCash,
            List<LedgerRow> ledger
    ) {
    }

    public record ReviewRow(
            Long id, Long telegramId, String username, String firstName,
            BigDecimal amountSom, Integer points, String serviceName, String recipientPhone, String recipientName,
            String status, String reviewReasons, LocalDateTime createdAt,
            Integer cashBalance, Integer giftBalance, Boolean referralBlocked,
            String reviewedBy, LocalDateTime reviewedAt, String errorMessage
    ) {
    }

    public record RefundResponse(String outcome, int bonusClawedBack, int referralClawedBack, int shortfall,
                                 LocalDateTime subscriptionEndDate) {
    }
}
