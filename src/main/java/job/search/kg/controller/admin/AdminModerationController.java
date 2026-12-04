package job.search.kg.controller.admin;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import job.search.kg.dto.moderation.ModerationDtos.*;
import job.search.kg.entity.ModerationCase;
import job.search.kg.service.moderation.ModerationService;
import job.search.kg.service.staff.StaffAccess;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** Модерация (ТЗ, п. 11). Оператор, старший, админ; права на решения — в сервисе. */
@RestController
@RequestMapping("/api/admin/ops/moderation")
@RequiredArgsConstructor
@Tag(name = "Admin Ops: модерация и жалобы")
public class AdminModerationController {

    private final StaffAccess access;
    private final ModerationService moderation;

    @GetMapping("/counts")
    public Counts counts(Authentication auth) {
        access.current(auth);
        return moderation.counts();
    }

    @GetMapping("/cases")
    @Operation(summary = "Случаи: tab = open / escalated / closed / all; kind = COMPLAINT / SUSPICIOUS / DUPLICATE")
    public Page<CaseRow> cases(@RequestParam(required = false) ModerationCase.Kind kind,
                               @RequestParam(required = false) String tab,
                               @RequestParam(required = false) ModerationCase.TargetType targetType,
                               @RequestParam(required = false) ModerationCase.Priority priority,
                               @RequestParam(required = false) String q,
                               @PageableDefault(size = 20) Pageable pageable,
                               Authentication auth) {
        access.current(auth);
        return moderation.list(kind, tab, targetType, priority, q, pageable);
    }

    @GetMapping("/cases/{id}")
    public CaseView get(@PathVariable Long id, Authentication auth) {
        access.current(auth);
        return moderation.get(id);
    }

    @PostMapping("/cases/{id}/decision")
    @Operation(summary = "APPROVE / FIX / DISMISS — оператор; REJECT / BLOCK (blockDays, banAuthor) — старший и админ")
    public CaseView decide(@PathVariable Long id, @RequestBody DecisionRequest req, Authentication auth) {
        return moderation.decide(id, req, access.current(auth));
    }

    @PostMapping("/cases/{id}/escalate")
    @Operation(summary = "Передать старшему оператору")
    public CaseView escalate(@PathVariable Long id, @RequestBody(required = false) EscalateRequest req, Authentication auth) {
        return moderation.escalate(id, req == null ? null : req.comment(), access.current(auth));
    }

    @PostMapping("/cases/{id}/unblock")
    public CaseView unblock(@PathVariable Long id, Authentication auth) {
        return moderation.unblock(id, access.current(auth));
    }

    @GetMapping("/review")
    @Operation(summary = "Ожидают проверки публикации: анкеты, вакансии, задания, услуги, компании")
    public List<ReviewItem> review(Authentication auth) {
        access.current(auth);
        return moderation.pendingReview();
    }

    @PostMapping("/review")
    @Operation(summary = "Одобрить / на исправление / отклонить публикацию (старший и админ)")
    public void reviewDecision(@RequestBody ReviewDecision req, Authentication auth) {
        moderation.review(req, access.current(auth));
    }

    @PostMapping("/scan")
    @Operation(summary = "Запустить авто-проверку сейчас (старший и админ)")
    public int scan(Authentication auth) {
        StaffAccess.requireSenior(access.current(auth));
        return moderation.scan();
    }
}
