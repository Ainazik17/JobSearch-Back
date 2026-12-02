package job.search.kg.dto.response.admin.pro;

import job.search.kg.entity.Payment;
import job.search.kg.entity.PointsTransaction;
import job.search.kg.entity.Subscription;
import job.search.kg.entity.SubscriptionAdminAction;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/** Ответы админки PRO */
public final class AdminProDtos {

    private AdminProDtos() {
    }

    public record SubscriptionRow(
            Long id, Long userId, Long telegramId, String username, String fullName,
            Subscription.PlanType planType, String planTitle, Subscription.Source source,
            LocalDateTime startDate, LocalDateTime endDate, long daysLeft, boolean active,
            String grantedBy, String paymentId) {
    }

    public record PaymentRow(
            Long id, String paymentId, String transactionId, String receiptNumber,
            Long userId, Long telegramId, String username,
            Subscription.PlanType planType, String planTitle, BigDecimal amount, String currency,
            Payment.PaymentStatus status, LocalDateTime createdAt, LocalDateTime completedAt,
            Boolean renewal, Integer bonusPoints, Integer referralPoints, Long referrerTelegramId,
            LocalDateTime subscriptionEndDate, String failureReason) {
    }

    public record BonusRow(
            Long id, LocalDateTime createdAt, Long userId, Long telegramId, String username,
            PointsTransaction.TransactionType type, int points, String description,
            String paymentId, Subscription.PlanType planType) {
    }

    public record ActionRow(
            Long id, LocalDateTime createdAt, String adminEmail, Long userId, Long telegramId,
            Long subscriptionId, SubscriptionAdminAction.Action action, Subscription.PlanType planType,
            Integer days, LocalDateTime endDateBefore, LocalDateTime endDateAfter, String reason) {
    }

    public record PlanStats(
            Subscription.PlanType planType, String title, long selections, long checkouts,
            long sales, long renewals, BigDecimal revenue, long bonusPoints, long referralPoints) {
    }

    public record Stats(
            LocalDateTime from, LocalDateTime to,
            long pageViews, long pageViewUsers,
            long planSelections, long planSelectionUsers,
            long checkoutsStarted, long successfulPayments, long failedPayments,
            long canceledPayments, long expiredPayments, long pendingPayments,
            long buyers, double conversionPct,
            BigDecimal revenue, long renewals, long newPurchases,
            long bonusPointsTotal, long referralPointsTotal,
            long activeSubscriptions, long usersWithExpiredOnly,
            List<PlanStats> byPlan) {
    }
}
