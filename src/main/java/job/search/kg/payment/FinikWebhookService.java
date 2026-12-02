package job.search.kg.payment;

import job.search.kg.dto.response.user.WebhookData;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Webhook эквайринга Finik. Подпись проверяет контроллер (FinikWebhookVerifier),
 * выдачу оплаченного и идемпотентность — PaymentFulfillmentService.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FinikWebhookService {

    private final PaymentFulfillmentService fulfillmentService;

    @Value("${finik.account-id:}")
    private String accountId;

    public PaymentFulfillmentService.Outcome processWebhook(WebhookData webhook) {
        log.info("Finik webhook: id={}, transactionId={}, status={}, amount={}, accountId={}",
                webhook.getId(), webhook.getTransactionId(), webhook.getStatus(), webhook.getAmount(), webhook.getAccountId());

        if (webhook.getAccountId() != null && !accountId.isBlank() && !accountId.equals(webhook.getAccountId())) {
            log.error("Finik webhook for another account {} ignored", webhook.getAccountId());
            return PaymentFulfillmentService.Outcome.IGNORED;
        }

        String paymentId = extractPaymentId(webhook);
        if (paymentId == null) {
            log.error("Cannot extract paymentId from webhook: id={}, transactionId={}, fields={}",
                    webhook.getId(), webhook.getTransactionId(), webhook.getFields());
            return PaymentFulfillmentService.Outcome.NOT_FOUND;
        }

        String status = webhook.getStatus() == null ? "" : webhook.getStatus().toUpperCase();
        return switch (status) {
            case "SUCCEEDED", "SUCCESS" -> fulfillmentService.confirmPaid(
                    paymentId, webhook.getTransactionId(), webhook.getReceiptNumber(), webhook.getAmount());
            case "FAILED", "CANCELED", "CANCELLED", "DECLINED", "REJECTED" ->
                    fulfillmentService.markFailed(paymentId, webhook.getTransactionId(), status);
            // Возврат денег покупателю — списываем начисленные бонусы и уменьшаем срок PRO
            case "REFUNDED", "REFUND", "REVERSED" ->
                    fulfillmentService.refund(paymentId, "Finik: " + status, "FINIK").outcome();
            default -> {
                // Промежуточный статус (PENDING/PROCESSING): ничего не меняем, ждём финального уведомления
                log.info("Finik webhook with non-final status {} for payment {}", status, paymentId);
                yield PaymentFulfillmentService.Outcome.IGNORED;
            }
        };
    }

    private String extractPaymentId(WebhookData webhook) {
        if (webhook.getFields() != null) {
            Object val = webhook.getFields().get("PaymentId");
            if (val instanceof String s && !s.isBlank()) return s;
            val = webhook.getFields().get("paymentId");
            if (val instanceof String s && !s.isBlank()) return s;
        }
        if (webhook.getId() != null && !webhook.getId().isBlank()) {
            return webhook.getId();
        }
        return null;
    }
}
