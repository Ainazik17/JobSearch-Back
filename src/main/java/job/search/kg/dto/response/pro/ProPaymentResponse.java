package job.search.kg.dto.response.pro;

import job.search.kg.entity.Payment;
import job.search.kg.entity.Subscription;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** Платёж за PRO: история в профиле и экран результата оплаты */
public record ProPaymentResponse(
        String paymentId,
        Subscription.PlanType planType,
        String planTitle,
        BigDecimal amount,
        String currency,
        Payment.PaymentStatus status,
        LocalDateTime createdAt,
        LocalDateTime completedAt,
        Integer bonusPoints,
        Boolean renewal,
        LocalDateTime subscriptionEndDate,
        String paymentUrl
) {
}
