package job.search.kg.controller.admin;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import job.search.kg.dto.staff.StaffDtos.*;
import job.search.kg.service.staff.DashboardService;
import job.search.kg.service.staff.StaffAccess;
import job.search.kg.service.staff.StaffService;
import job.search.kg.service.staff.StaffStatsService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Операционная часть админки: доступна оператору, старшему и администратору (SecurityConfig: /api/admin/ops/**).
 * Внутри — проверки по матрице прав (StaffAccess): управление сотрудниками — только администратор.
 */
@RestController
@RequestMapping("/api/admin/ops")
@RequiredArgsConstructor
@Tag(name = "Admin Ops")
public class AdminOpsController {

    private final StaffAccess access;
    private final StaffService staffService;
    private final DashboardService dashboardService;
    private final StaffStatsService statsService;

    @GetMapping("/me")
    @Operation(summary = "Текущий сотрудник, роль и доступные разделы")
    public Me me(Authentication auth) {
        return staffService.me(access.current(auth));
    }

    @GetMapping("/dashboard")
    public Dashboard dashboard(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime from,
                               @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime to,
                               @RequestParam(defaultValue = "DAY") DashboardService.Bucket bucket, Authentication auth) {
        access.current(auth);
        return dashboardService.dashboard(from, to, bucket);
    }

    // ---------- Сотрудники ----------

    @GetMapping("/staff")
    public List<StaffView> staff(Authentication auth) {
        StaffAccess.requireSenior(access.current(auth));
        return staffService.list();
    }

    @PostMapping("/staff")
    public StaffView create(@RequestBody CreateStaffRequest req, Authentication auth) {
        return staffService.create(req, access.current(auth));
    }

    @PatchMapping("/staff/{id}")
    public StaffView update(@PathVariable Long id, @RequestBody UpdateStaffRequest req, Authentication auth) {
        return staffService.update(id, req, access.current(auth));
    }

    @PostMapping("/staff/{id}/block")
    public StaffView block(@PathVariable Long id, @RequestBody BlockRequest req, Authentication auth) {
        return staffService.setBlocked(id, true, req == null ? null : req.reason(), access.current(auth));
    }

    @PostMapping("/staff/{id}/unblock")
    public StaffView unblock(@PathVariable Long id, Authentication auth) {
        return staffService.setBlocked(id, false, null, access.current(auth));
    }

    @PostMapping("/staff/{id}/password")
    public void password(@PathVariable Long id, @RequestBody PasswordRequest req, Authentication auth) {
        staffService.resetPassword(id, req == null ? null : req.password(), access.current(auth));
    }

    @GetMapping("/staff/stats")
    @Operation(summary = "Статистика сотрудников: старший и админ видят всех, оператор — себя")
    public List<StaffStats> stats(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime from,
                                  @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime to,
                                  Authentication auth) {
        return statsService.stats(access.current(auth), from, to);
    }

    @GetMapping("/staff/{id}/activity")
    @Operation(summary = "Активность сотрудника по дням и последние ошибки")
    public StaffActivity activity(@PathVariable Long id,
                                  @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime from,
                                  @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime to,
                                  Authentication auth) {
        return statsService.activity(access.current(auth), id, from, to);
    }

    @GetMapping("/staff/permissions")
    @Operation(summary = "Права, которые администратор может выдать сверх роли")
    public java.util.Map<String, String> grantable(Authentication auth) {
        access.current(auth);
        return StaffAccess.GRANTABLE;
    }

    // ---------- Журнал ----------

    @GetMapping("/audit")
    @Operation(summary = "Единый журнал действий: администратор и старший — все, оператор — свои")
    public Page<AuditRow> audit(@RequestParam(required = false) Long adminId,
                                @RequestParam(required = false) String entityType,
                                @RequestParam(required = false) String action,
                                @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime from,
                                @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime to,
                                @RequestParam(required = false) String q,
                                @PageableDefault(size = 50) Pageable pageable, Authentication auth) {
        return staffService.audit(access.current(auth), adminId, entityType, action, from, to, q, pageable);
    }
}
