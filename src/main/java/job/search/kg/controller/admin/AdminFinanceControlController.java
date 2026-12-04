package job.search.kg.controller.admin;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import job.search.kg.dto.response.admin.bonus.AdminBonusDtos;
import job.search.kg.dto.response.admin.pro.AdminProDtos;
import job.search.kg.dto.staff.StaffDtos.AuditRow;
import job.search.kg.entity.Admin;
import job.search.kg.service.admin.AdminBonusService;
import job.search.kg.service.admin.AdminProService;
import job.search.kg.service.staff.StaffAccess;
import job.search.kg.service.staff.StaffService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;

/**
 * Финансовый контроль (ТЗ, п. 13): показатели и журнал финансовых операций — только просмотр.
 * Доступ: администратор и сотрудники с выданным правом finance.view. Сами действия с деньгами
 * (выводы, возвраты, PRO вручную, баланс баллов) — только администратор, в разделе «WORK KG PRO и бонусы».
 */
@RestController
@RequestMapping("/api/admin/ops/finance")
@RequiredArgsConstructor
@Tag(name = "Admin Ops: финансовый контроль")
public class AdminFinanceControlController {

    private final StaffAccess access;
    private final AdminBonusService bonusService;
    private final AdminProService proService;
    private final StaffService staffService;

    public record Summary(AdminBonusDtos.Finance bonus, AdminProDtos.Stats pro) {
    }

    @GetMapping("/summary")
    @Operation(summary = "Выручка, PRO, начисления, траты, выводы, возвраты за период")
    public Summary summary(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime from,
                           @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime to,
                           Authentication auth) {
        StaffAccess.require(access.current(auth), "finance.view");
        return new Summary(bonusService.finance(from, to), proService.stats(from, to));
    }

    @GetMapping("/journal")
    @Operation(summary = "Журнал финансовых операций и выгрузок")
    public Page<AuditRow> journal(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime from,
                                  @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime to,
                                  @RequestParam(required = false) String q,
                                  @PageableDefault(size = 50) Pageable pageable, Authentication auth) {
        Admin a = access.current(auth);
        StaffAccess.require(a, "finance.view");
        return staffService.financeJournal(from, to, q, pageable);
    }
}
