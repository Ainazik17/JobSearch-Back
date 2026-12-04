package job.search.kg.service.staff;

import job.search.kg.entity.Admin;
import job.search.kg.entity.AdminAudit;
import job.search.kg.repo.AdminAuditRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.StringJoiner;

/**
 * Единый журнал действий сотрудников. Пишется в той же транзакции, что и само действие:
 * если действие откатилось — записи нет, если записи нет — действия тоже нет.
 */
@Service
@RequiredArgsConstructor
public class AuditService {

    private final AdminAuditRepository repository;
    private final job.search.kg.repo.AdminRepository adminRepository;

    @Transactional(propagation = Propagation.MANDATORY)
    public void log(Admin admin, String action, String entityType, Long entityId, String summary, String changes) {
        AdminAudit a = new AdminAudit();
        if (admin != null) {
            a.setAdminId(admin.getId());
            a.setAdminEmail(admin.getEmail());
            a.setAdminRole(admin.getRole() == null ? null : admin.getRole().name());
        }
        a.setAction(action);
        a.setEntityType(entityType);
        a.setEntityId(entityId);
        a.setSummary(cut(summary, 1000));
        a.setChanges(changes);
        a.setCreatedAt(LocalDateTime.now());
        repository.save(a);
    }

    /**
     * Запись из старых разделов админки, где известен только email сотрудника (финансы, пользователи, выгрузки).
     * Присоединяется к транзакции действия, если она есть, иначе пишется своей.
     */
    @Transactional
    public void record(String adminEmail, String action, String entityType, Long entityId, String summary, String changes) {
        Admin admin = adminEmail == null ? null : adminRepository.findByEmail(adminEmail).orElse(null);
        log(admin, action, entityType, entityId, summary, changes);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void log(Admin admin, String action, String entityType, Long entityId, String summary) {
        log(admin, action, entityType, entityId, summary, null);
    }

    /** «поле: было → стало» для изменившихся полей; null — если ничего не поменялось */
    public static String diff(Map<String, Object> before, Map<String, Object> after) {
        StringJoiner j = new StringJoiner("\n");
        Map<String, Object> all = new LinkedHashMap<>(before);
        after.forEach(all::putIfAbsent);
        for (String k : all.keySet()) {
            Object b = before.get(k), a = after.get(k);
            if (!Objects.equals(str(b), str(a))) j.add(k + ": " + str(b) + " → " + str(a));
        }
        return j.length() == 0 ? null : j.toString();
    }

    private static String str(Object o) {
        if (o == null) return "—";
        String s = o.toString();
        return s.length() > 200 ? s.substring(0, 197) + "…" : s;
    }

    private static String cut(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
