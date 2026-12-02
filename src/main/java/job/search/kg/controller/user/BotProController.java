package job.search.kg.controller.user;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import job.search.kg.dto.request.user.ProEventRequest;
import job.search.kg.dto.response.pro.ProPaymentResponse;
import job.search.kg.dto.response.pro.ProPlanResponse;
import job.search.kg.service.pro.ProService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** WORK KG PRO в Mini App. Статус подписки — GET /api/bot/subscriptions/{telegramId}/status, оплата — POST /api/bot/payments/create/{telegramId}. */
@RestController
@RequestMapping("/api/bot/pro")
@RequiredArgsConstructor
@Tag(name = "WORK KG PRO")
public class BotProController {

    private final ProService proService;

    @GetMapping("/plans")
    @Operation(summary = "Тарифы PRO: цена, срок, бонусные баллы, метки")
    public List<ProPlanResponse> plans() {
        return proService.plans();
    }

    @GetMapping("/{telegramId}/payments")
    @Operation(summary = "История платежей за PRO")
    public List<ProPaymentResponse> history(@PathVariable Long telegramId) {
        return proService.history(telegramId);
    }

    @GetMapping("/{telegramId}/payments/{paymentId}")
    @Operation(summary = "Статус платежа (повторная проверка после возврата с оплаты)")
    public ProPaymentResponse payment(@PathVariable Long telegramId, @PathVariable String paymentId) {
        return proService.payment(telegramId, paymentId);
    }

    @PostMapping("/{telegramId}/events")
    @Operation(summary = "Аналитика: просмотр страницы PRO или выбор тарифа")
    public ResponseEntity<Void> track(@PathVariable Long telegramId, @RequestBody ProEventRequest request) {
        proService.track(telegramId, request.getEvent(), request.getPlanType());
        return ResponseEntity.noContent().build();
    }
}
