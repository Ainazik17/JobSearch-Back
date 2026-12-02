package job.search.kg.controller.admin;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import job.search.kg.dto.support.SupportDtos.*;
import job.search.kg.entity.SupportTicket;
import job.search.kg.service.support.AdminSupportService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** Техподдержка для сотрудников. Роли: ADMIN и SUPPORT; управление операторами — только ADMIN. */
@RestController
@RequestMapping("/api/admin/support")
@RequiredArgsConstructor
@PreAuthorize("hasAnyRole('ADMIN','SUPPORT')")
@Tag(name = "Admin Support")
public class AdminSupportController {

    private final AdminSupportService service;

    @GetMapping("/stats")
    public SupportStats stats() {
        return service.stats();
    }

    @GetMapping("/tickets")
    @Operation(summary = "Обращения: фильтр по статусу, категории, оператору; поиск по №, имени, телефону, @нику, Telegram ID")
    public Page<AdminTicketRow> tickets(@RequestParam(required = false) SupportTicket.Status status,
                                        @RequestParam(required = false) SupportTicket.Category category,
                                        @RequestParam(required = false) Long assignedId,
                                        @RequestParam(required = false) Boolean unassigned,
                                        @RequestParam(required = false) String q,
                                        @PageableDefault(size = 20, sort = "updatedAt", direction = Sort.Direction.DESC) Pageable pageable) {
        return service.list(status, category, assignedId, unassigned, q, pageable);
    }

    @GetMapping("/tickets/{id}")
    public AdminTicketView ticket(@PathVariable Long id, Authentication auth) {
        return service.get(id, service.currentAdmin(auth.getName()));
    }

    @PostMapping("/tickets/{id}/reply")
    public AdminTicketView reply(@PathVariable Long id, @RequestBody OperatorReplyRequest req, Authentication auth) {
        return service.reply(id, req, service.currentAdmin(auth.getName()));
    }

    @PostMapping("/tickets/{id}/notes")
    @Operation(summary = "Внутренний комментарий — пользователь его не видит")
    public AdminTicketView note(@PathVariable Long id, @RequestBody NoteRequest req, Authentication auth) {
        return service.note(id, req, service.currentAdmin(auth.getName()));
    }

    @PostMapping("/tickets/{id}/status")
    public AdminTicketView status(@PathVariable Long id, @RequestBody StatusRequest req, Authentication auth) {
        return service.status(id, req, service.currentAdmin(auth.getName()));
    }

    @PostMapping("/tickets/{id}/assign")
    public AdminTicketView assign(@PathVariable Long id, @RequestBody(required = false) AssignRequest req, Authentication auth) {
        return service.assign(id, req, service.currentAdmin(auth.getName()));
    }

    @GetMapping("/operators")
    public List<OperatorView> operators() {
        return service.operators();
    }

    @PostMapping("/operators")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Создать оператора поддержки (роль SUPPORT)")
    public OperatorView createOperator(@RequestBody CreateOperatorRequest req, Authentication auth) {
        return service.createOperator(req, service.currentAdmin(auth.getName()));
    }

    @PostMapping("/operators/{id}/active")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Void> setActive(@PathVariable Long id, @RequestParam boolean active, Authentication auth) {
        service.setOperatorActive(id, active, service.currentAdmin(auth.getName()));
        return ResponseEntity.ok().build();
    }

    @GetMapping("/audit")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Журнал действий сотрудников поддержки")
    public Page<AuditView> audit(@PageableDefault(size = 50) Pageable pageable) {
        return service.auditLog(pageable);
    }
}
