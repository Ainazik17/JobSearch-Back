package job.search.kg.service.staff;

import jakarta.persistence.criteria.Predicate;
import job.search.kg.dto.staff.StaffDtos.*;
import job.search.kg.entity.Admin;
import job.search.kg.entity.AdminAudit;
import job.search.kg.exceptions.ConflictException;
import job.search.kg.exceptions.ResourceNotFoundException;
import job.search.kg.repo.AdminAuditRepository;
import job.search.kg.repo.AdminRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;

/** Сотрудники (ТЗ, п. 9): создание, роли, блокировка, пароль. Всё — в журнал. */
@Service
@RequiredArgsConstructor
public class StaffService {

    private final AdminRepository adminRepository;
    private final AdminAuditRepository auditRepository;
    private final AuditService audit;
    private final PasswordEncoder passwordEncoder;

    @Transactional(readOnly = true)
    public List<StaffView> list() {
        return adminRepository.findAll().stream()
                .sorted(Comparator.comparing((Admin a) -> !Boolean.TRUE.equals(a.getIsActive()))
                        .thenComparing(a -> a.getRole().ordinal()).thenComparing(Admin::getName, Comparator.nullsLast(String::compareTo)))
                .map(StaffService::view).toList();
    }

    @Transactional
    public StaffView create(CreateStaffRequest req, Admin by) {
        StaffAccess.requireAdmin(by);
        if (req == null || req.email() == null || !req.email().contains("@")) throw new IllegalArgumentException("Укажите email");
        if (req.password() == null || req.password().length() < 8) throw new IllegalArgumentException("Пароль — минимум 8 символов");
        String email = req.email().trim().toLowerCase(Locale.ROOT);
        if (adminRepository.findByEmail(email).isPresent()) throw new ConflictException("Такой email уже есть");
        Admin.AdminRole role = req.role() == null ? Admin.AdminRole.OPERATOR : req.role();
        Admin a = Admin.builder()
                .email(email)
                .name(req.name() == null || req.name().isBlank() ? email : req.name().trim())
                .passwordHash(passwordEncoder.encode(req.password()))
                .role(role)
                .isActive(true)
                .createdAt(LocalDateTime.now())
                .build();
        adminRepository.save(a);
        audit.log(by, "STAFF_CREATE", "STAFF", a.getId(), a.getName() + " (" + email + "), роль " + role);
        return view(a);
    }

    @Transactional
    public StaffView update(Long id, UpdateStaffRequest req, Admin by) {
        StaffAccess.requireAdmin(by);
        Admin a = get(id);
        Map<String, Object> before = Map.of("Имя", nz(a.getName()), "Роль", a.getRole(), "Доп. права", String.join(", ", StaffAccess.extras(a)));
        if (req.name() != null && !req.name().isBlank()) a.setName(req.name().trim());
        if (req.permissions() != null) {
            List<String> bad = req.permissions().stream().filter(x -> !StaffAccess.GRANTABLE.containsKey(x)).toList();
            if (!bad.isEmpty()) throw new IllegalArgumentException("Эти права выдать нельзя: " + String.join(", ", bad));
            a.setExtraPermissions(req.permissions().isEmpty() ? null : String.join(",", req.permissions().stream().distinct().toList()));
        }
        if (req.role() != null && req.role() != a.getRole()) {
            if (a.getRole() == Admin.AdminRole.ADMIN) ensureAnotherAdmin(a);
            a.setRole(req.role());
        }
        a.setUpdatedAt(LocalDateTime.now());
        adminRepository.save(a);
        String changes = AuditService.diff(before, Map.of("Имя", nz(a.getName()), "Роль", a.getRole(), "Доп. права", String.join(", ", StaffAccess.extras(a))));
        if (changes != null) audit.log(by, "STAFF_UPDATE", "STAFF", a.getId(), a.getEmail(), changes);
        return view(a);
    }

    @Transactional
    public StaffView setBlocked(Long id, boolean blocked, String reason, Admin by) {
        StaffAccess.requireAdmin(by);
        Admin a = get(id);
        if (a.getId().equals(by.getId())) throw new ConflictException("Нельзя заблокировать себя");
        if (blocked) {
            if (reason == null || reason.isBlank()) throw new IllegalArgumentException("Укажите причину блокировки");
            if (a.getRole() == Admin.AdminRole.ADMIN) ensureAnotherAdmin(a);
        }
        a.setIsActive(!blocked);
        a.setBlockedReason(blocked ? reason.trim() : null);
        a.setUpdatedAt(LocalDateTime.now());
        adminRepository.save(a);
        audit.log(by, blocked ? "STAFF_BLOCK" : "STAFF_UNBLOCK", "STAFF", a.getId(), a.getEmail() + (blocked ? ": " + reason : ""));
        return view(a);
    }

    @Transactional
    public void resetPassword(Long id, String password, Admin by) {
        StaffAccess.requireAdmin(by);
        if (password == null || password.length() < 8) throw new IllegalArgumentException("Пароль — минимум 8 символов");
        Admin a = get(id);
        a.setPasswordHash(passwordEncoder.encode(password));
        a.setUpdatedAt(LocalDateTime.now());
        adminRepository.save(a);
        // сам пароль в журнал не пишем
        audit.log(by, "STAFF_PASSWORD", "STAFF", a.getId(), a.getEmail());
    }

    /** Журнал: администратор и старший видят всё, оператор — только свои действия */
    @Transactional(readOnly = true)
    public Page<AuditRow> audit(Admin viewer, Long adminId, String entityType, String action, LocalDateTime from,
                                LocalDateTime to, String q, Pageable pageable) {
        Long onlyAdmin = StaffAccess.has(viewer, "audit.all") ? adminId : viewer.getId();
        Specification<AdminAudit> spec = (root, query, cb) -> {
            List<Predicate> p = new ArrayList<>();
            if (onlyAdmin != null) p.add(cb.equal(root.get("adminId"), onlyAdmin));
            if (entityType != null && !entityType.isBlank()) p.add(cb.equal(root.get("entityType"), entityType));
            if (action != null && !action.isBlank()) p.add(cb.equal(root.get("action"), action));
            if (from != null) p.add(cb.greaterThanOrEqualTo(root.get("createdAt"), from));
            if (to != null) p.add(cb.lessThan(root.get("createdAt"), to));
            if (q != null && !q.isBlank()) {
                String like = "%" + q.trim().toLowerCase(Locale.ROOT) + "%";
                List<Predicate> or = new ArrayList<>();
                or.add(cb.like(cb.lower(cb.coalesce(root.get("summary"), "")), like));
                or.add(cb.like(cb.lower(cb.coalesce(root.get("adminEmail"), "")), like));
                String digits = q.replaceAll("\\D", "");
                if (!digits.isEmpty() && digits.length() < 18) or.add(cb.equal(root.get("entityId"), Long.parseLong(digits)));
                p.add(cb.or(or.toArray(new Predicate[0])));
            }
            query.orderBy(cb.desc(root.get("createdAt")));
            return cb.and(p.toArray(new Predicate[0]));
        };
        return auditRepository.findAll(spec, pageable)
                .map(a -> new AuditRow(a.getId(), a.getAdminId(), a.getAdminEmail(), a.getAdminRole(), a.getAction(),
                        a.getEntityType(), a.getEntityId(), a.getSummary(), a.getChanges(), a.getCreatedAt()));
    }

    /** Журнал финансовых операций: FINANCE_*, выгрузки, изменения настроек выводов */
    @Transactional(readOnly = true)
    public Page<AuditRow> financeJournal(LocalDateTime from, LocalDateTime to, String q, Pageable pageable) {
        Specification<AdminAudit> spec = (root, query, cb) -> {
            List<Predicate> p = new ArrayList<>();
            p.add(cb.or(cb.like(root.get("action"), "FINANCE\\_%", '\\'), cb.equal(root.get("action"), "EXPORT"),
                    cb.equal(root.get("action"), "SETTINGS_UPDATE")));
            if (from != null) p.add(cb.greaterThanOrEqualTo(root.get("createdAt"), from));
            if (to != null) p.add(cb.lessThan(root.get("createdAt"), to));
            if (q != null && !q.isBlank()) {
                String like = "%" + q.trim().toLowerCase(Locale.ROOT) + "%";
                p.add(cb.or(cb.like(cb.lower(cb.coalesce(root.get("summary"), "")), like),
                        cb.like(cb.lower(cb.coalesce(root.get("adminEmail"), "")), like)));
            }
            query.orderBy(cb.desc(root.get("createdAt")));
            return cb.and(p.toArray(new Predicate[0]));
        };
        return auditRepository.findAll(spec, pageable)
                .map(a -> new AuditRow(a.getId(), a.getAdminId(), a.getAdminEmail(), a.getAdminRole(), a.getAction(),
                        a.getEntityType(), a.getEntityId(), a.getSummary(), a.getChanges(), a.getCreatedAt()));
    }

    public Me me(Admin a) {
        return new Me(a.getId(), a.getEmail(), a.getName(), a.getRole(), StaffAccess.permissions(a));
    }

    private void ensureAnotherAdmin(Admin a) {
        long admins = adminRepository.findAll().stream()
                .filter(x -> x.getRole() == Admin.AdminRole.ADMIN && Boolean.TRUE.equals(x.getIsActive()) && !x.getId().equals(a.getId()))
                .count();
        if (admins == 0) throw new ConflictException("Должен остаться хотя бы один активный администратор");
    }

    private Admin get(Long id) {
        return adminRepository.findById(id).orElseThrow(() -> new ResourceNotFoundException("Сотрудник не найден"));
    }

    static StaffView view(Admin a) {
        return new StaffView(a.getId(), a.getEmail(), a.getName(), a.getRole(), Boolean.TRUE.equals(a.getIsActive()),
                a.getBlockedReason(), a.getCreatedAt(), a.getLastLogin(), StaffAccess.extras(a));
    }

    private static Object nz(Object o) {
        return o == null ? "" : o;
    }
}
