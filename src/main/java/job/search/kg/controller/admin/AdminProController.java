package job.search.kg.controller.admin;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import job.search.kg.dto.request.admin.ProDeactivateRequest;
import job.search.kg.dto.request.admin.ProGrantRequest;
import job.search.kg.dto.response.admin.pro.AdminProDtos.*;
import job.search.kg.entity.Payment;
import job.search.kg.entity.Subscription;
import job.search.kg.service.admin.AdminProService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Map;

@RestController
@RequestMapping("/api/admin/pro")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "Admin WORK KG PRO")
public class AdminProController {

    private final AdminProService service;
    private final job.search.kg.service.admin.AdminBonusService bonusService;
    private final job.search.kg.service.staff.AuditService audit;

    @GetMapping("/stats")
    @Operation(summary = "Воронка, выручка, продажи по тарифам, продления, бонусы")
    public Stats stats(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime from,
                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime to) {
        return service.stats(from, to);
    }

    @GetMapping("/subscriptions")
    @Operation(summary = "Подписки: активные / истёкшие, фильтры по тарифу и сроку")
    public Page<SubscriptionRow> subscriptions(
            @RequestParam(defaultValue = "ALL") AdminProService.SubStatus status,
            @RequestParam(required = false) Subscription.PlanType planType,
            @RequestParam(required = false) Subscription.Source source,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime endFrom,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime endTo,
            @RequestParam(required = false) Integer endsWithinDays,
            @RequestParam(required = false) String q,
            Pageable pageable) {
        return service.subscriptions(status, planType, source, endFrom, endTo, endsWithinDays, q, pageable);
    }

    @GetMapping("/payments")
    @Operation(summary = "История платежей за PRO")
    public Page<PaymentRow> payments(
            @RequestParam(required = false) Payment.PaymentStatus status,
            @RequestParam(required = false) Subscription.PlanType planType,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime to,
            @RequestParam(required = false) String q,
            Pageable pageable) {
        return service.payments(status, planType, from, to, q, pageable);
    }

    @GetMapping("/bonuses")
    @Operation(summary = "Начисления за покупку PRO и реферальные 10%")
    public Page<BonusRow> bonuses(@RequestParam(required = false) Long telegramId, Pageable pageable) {
        return service.bonuses(telegramId, pageable);
    }

    @GetMapping("/actions")
    @Operation(summary = "Журнал ручных выдач и отключений")
    public Page<ActionRow> actions(@RequestParam(required = false) Long telegramId, Pageable pageable) {
        return service.actions(telegramId, pageable);
    }

    @PostMapping("/grant")
    @Operation(summary = "Выдать / продлить PRO вручную (дни добавляются к остатку)")
    public ResponseEntity<Map<String, Object>> grant(@RequestBody ProGrantRequest request, Authentication auth) {
        Subscription s = service.grant(request, auth.getName());
        audit.record(auth.getName(), "FINANCE_PRO_GRANT", "SUBSCRIPTION", s.getId(),
                "PRO " + s.getPlanType() + " до " + s.getEndDate() + " для " + (request.getTelegramId() != null ? "tg " + request.getTelegramId() : "@" + request.getUsername())
                        + (request.getDays() != null ? ", +" + request.getDays() + " дн." : "") + (request.getReason() != null ? " (" + request.getReason() + ")" : ""), null);
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                "subscriptionId", s.getId(), "endDate", s.getEndDate(), "planType", s.getPlanType()));
    }

    @PostMapping("/subscriptions/{id}/deactivate")
    @Operation(summary = "Отключить подписку")
    public ResponseEntity<Void> deactivate(@PathVariable Long id, @RequestBody(required = false) ProDeactivateRequest request,
                                           Authentication auth) {
        service.deactivate(id, request != null ? request.getReason() : null, auth.getName());
        audit.record(auth.getName(), "FINANCE_PRO_DEACTIVATE", "SUBSCRIPTION", id,
                "Подписка отключена" + (request != null && request.getReason() != null ? ": " + request.getReason() : ""), null);
        return ResponseEntity.ok().build();
    }

    // ---------- Бонусная система: финансы, выводы, возвраты, рефералка ----------

    @GetMapping("/finance")
    @Operation(summary = "Начисления, выводы, возвраты, реферальные продажи, продления, обязательства и расходы на бонусы")
    public job.search.kg.dto.response.admin.bonus.AdminBonusDtos.Finance finance(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime to) {
        return bonusService.finance(from, to);
    }

    @GetMapping("/withdrawals")
    @Operation(summary = "Выводы баллов (по умолчанию — ожидающие проверки)")
    public Page<job.search.kg.dto.response.admin.bonus.AdminBonusDtos.ReviewRow> withdrawals(
            @RequestParam(defaultValue = "REVIEW") String status, Pageable pageable) {
        return bonusService.withdrawals("ALL".equalsIgnoreCase(status) ? null
                : job.search.kg.entity.Withdrawal.WithdrawalStatus.valueOf(status.toUpperCase()), pageable);
    }

    @PostMapping("/withdrawals/{id}/approve")
    @Operation(summary = "Одобрить вывод на проверке и отправить в банк")
    public job.search.kg.dto.response.admin.bonus.AdminBonusDtos.ReviewRow approveWithdrawal(@PathVariable Long id, Authentication auth) {
        var r = bonusService.approve(id, auth.getName());
        audit.record(auth.getName(), "FINANCE_WITHDRAWAL_APPROVE", "WITHDRAWAL", id,
                "Вывод " + r.amountSom() + " сом одобрен, статус банка: " + r.status(), null);
        return r;
    }

    @PostMapping("/withdrawals/{id}/reject")
    @Operation(summary = "Отклонить вывод на проверке, баллы вернуть")
    public job.search.kg.dto.response.admin.bonus.AdminBonusDtos.ReviewRow rejectWithdrawal(
            @PathVariable Long id, @RequestBody(required = false) ProDeactivateRequest request, Authentication auth) {
        var r = bonusService.reject(id, request != null ? request.getReason() : null, auth.getName());
        audit.record(auth.getName(), "FINANCE_WITHDRAWAL_REJECT", "WITHDRAWAL", id,
                "Вывод " + r.amountSom() + " сом отклонён, баллы возвращены" + (request != null && request.getReason() != null ? ": " + request.getReason() : ""), null);
        return r;
    }

    @PostMapping("/payments/{paymentId}/refund")
    @Operation(summary = "Возврат платежа: списать бонус и реферальные 10%, уменьшить срок PRO. Деньги возвращаются в кабинете Finik")
    public job.search.kg.dto.response.admin.bonus.AdminBonusDtos.RefundResponse refund(
            @PathVariable String paymentId, @RequestBody ProDeactivateRequest request, Authentication auth) {
        var r = bonusService.refund(paymentId, request.getReason(), auth.getName());
        audit.record(auth.getName(), "FINANCE_REFUND", "PAYMENT", null,
                "Возврат платежа " + paymentId + ": " + request.getReason() + " · списано бонуса " + r.bonusClawedBack()
                        + ", реферальных " + r.referralClawedBack() + (r.shortfall() > 0 ? ", не хватило " + r.shortfall() : ""), null);
        return r;
    }

    @PostMapping("/users/{telegramId}/referral-block")
    @Operation(summary = "Запретить / разрешить реферальные начисления пользователю")
    public ResponseEntity<Void> referralBlock(@PathVariable Long telegramId,
                                              @RequestParam boolean blocked,
                                              @RequestBody(required = false) ProDeactivateRequest request,
                                              Authentication auth) {
        bonusService.setReferralBlocked(telegramId, blocked, request != null ? request.getReason() : null, auth.getName());
        audit.record(auth.getName(), blocked ? "FINANCE_REFERRAL_BLOCK" : "FINANCE_REFERRAL_UNBLOCK", "USER", telegramId,
                (blocked ? "Реферальные начисления запрещены" : "Реферальные начисления разрешены") + " для tg " + telegramId
                        + (request != null && request.getReason() != null ? ": " + request.getReason() : ""), null);
        return ResponseEntity.ok().build();
    }

    @GetMapping("/export/subscriptions.csv")
    public ResponseEntity<byte[]> exportSubscriptions(
            @RequestParam(defaultValue = "ALL") AdminProService.SubStatus status,
            @RequestParam(required = false) Subscription.PlanType planType, Authentication auth) {
        audit.record(auth.getName(), "EXPORT", "SUBSCRIPTION", null, "Выгрузка подписок (CSV): " + status + (planType != null ? ", " + planType : ""), null);
        return csv("pro-subscriptions.csv", service.subscriptionsCsv(status, planType));
    }

    @GetMapping("/export/payments.csv")
    public ResponseEntity<byte[]> exportPayments(
            @RequestParam(required = false) Payment.PaymentStatus status,
            @RequestParam(required = false) Subscription.PlanType planType,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime to, Authentication auth) {
        audit.record(auth.getName(), "EXPORT", "PAYMENT", null, "Выгрузка платежей (CSV)" + (from != null ? " с " + from.toLocalDate() : "")
                + (to != null ? " по " + to.toLocalDate() : ""), null);
        return csv("pro-payments.csv", service.paymentsCsv(status, planType, from, to));
    }

    private static ResponseEntity<byte[]> csv(String name, String body) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + name + "\"")
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .body(body.getBytes(StandardCharsets.UTF_8));
    }
}
