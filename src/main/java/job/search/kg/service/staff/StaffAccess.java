package job.search.kg.service.staff;

import job.search.kg.entity.Admin;
import job.search.kg.exceptions.ResourceNotFoundException;
import job.search.kg.repo.AdminRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

import java.util.*;

/**
 * Матрица прав (ТЗ, п. 9 и 13). Серверная проверка — интерфейс только скрывает недоступное.
 * Финансы, начисления баллов, выводы, выгрузки, сотрудники и настройки — только ADMIN (см. SecurityConfig).
 */
@Component
@RequiredArgsConstructor
public class StaffAccess {

    private final AdminRepository adminRepository;

    public Admin current(Authentication auth) {
        if (auth == null) throw new AccessDeniedException("Нужно войти");
        Admin a = adminRepository.findByEmail(auth.getName())
                .orElseThrow(() -> new ResourceNotFoundException("Сотрудник не найден"));
        if (!Boolean.TRUE.equals(a.getIsActive())) throw new AccessDeniedException("Доступ отключён");
        return a;
    }

    public static boolean isAdmin(Admin a) {
        return a.getRole() == Admin.AdminRole.ADMIN;
    }

    /** Старший оператор или администратор: контроль сотрудников, модерация, назначение обращений */
    public static boolean isSenior(Admin a) {
        return a.getRole() == Admin.AdminRole.ADMIN || a.getRole() == Admin.AdminRole.SENIOR_OPERATOR;
    }

    public static void requireSenior(Admin a) {
        if (!isSenior(a)) throw new AccessDeniedException("Нужны права старшего оператора");
    }

    public static void requireAdmin(Admin a) {
        if (!isAdmin(a)) throw new AccessDeniedException("Нужны права администратора");
    }

    /**
     * Права, которые администратор может выдать сотруднику сверх роли («Управление правами», ТЗ п. 9).
     * Начислять и списывать баллы, проводить выводы и возвраты, выгружать базу, менять настройки — только роль
     * администратора, такие права не выдаются (ТЗ, п. 13).
     */
    public static final Map<String, String> GRANTABLE = new LinkedHashMap<>(Map.of(
            "finance.view", "Финансовый контроль — только просмотр",
            "staff.stats", "Статистика всех сотрудников",
            "audit.all", "Весь журнал действий"));

    /** Ключи разделов для меню админки */
    public static List<String> permissions(Admin a) {
        List<String> p = new ArrayList<>(List.of("dashboard", "support", "audit.own"));
        if (isSenior(a)) p.addAll(List.of("audit.all", "staff.view", "staff.stats", "support.assign"));
        if (isAdmin(a)) p.addAll(List.of("finance", "finance.view", "staff.manage", "settings", "export", "legacy"));
        for (String extra : extras(a)) if (!p.contains(extra)) p.add(extra);
        return p;
    }

    public static boolean has(Admin a, String permission) {
        return permissions(a).contains(permission);
    }

    public static void require(Admin a, String permission) {
        if (!has(a, permission)) throw new AccessDeniedException("Нет доступа к этому разделу");
    }

    /** Выданные права (только из разрешённого списка) */
    public static List<String> extras(Admin a) {
        if (a.getExtraPermissions() == null || a.getExtraPermissions().isBlank()) return List.of();
        return Arrays.stream(a.getExtraPermissions().split(",")).map(String::trim).filter(GRANTABLE::containsKey).distinct().toList();
    }
}
