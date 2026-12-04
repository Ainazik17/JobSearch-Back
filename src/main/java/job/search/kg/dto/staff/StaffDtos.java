package job.search.kg.dto.staff;

import job.search.kg.entity.Admin;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

public final class StaffDtos {
    private StaffDtos() {
    }

    public record StaffView(Long id, String email, String name, Admin.AdminRole role, boolean active, String blockedReason,
                            LocalDateTime createdAt, LocalDateTime lastLogin, List<String> extraPermissions) {
    }

    public record CreateStaffRequest(String email, String name, String password, Admin.AdminRole role) {
    }

    /** permissions — права сверх роли (null — не менять) */
    public record UpdateStaffRequest(String name, Admin.AdminRole role, List<String> permissions) {
    }

    public record BlockRequest(String reason) {
    }

    public record PasswordRequest(String password) {
    }

    public record Me(Long id, String email, String name, Admin.AdminRole role, List<String> permissions) {
    }

    public record AuditRow(Long id, Long adminId, String adminEmail, String adminRole, String action, String entityType,
                           Long entityId, String summary, String changes, LocalDateTime createdAt) {
    }

    /** Dashboard (ТЗ, п. 2) */
    public record Dashboard(LocalDateTime from, LocalDateTime to, String bucket,
                            long users, long jobSeekers, long employers, long activeVacancies, long activeGigs,
                            long activeOffers, long activePro, long openTickets, long newTickets,
                            long registrationsToday, long registrationsInPeriod,
                            long resumesInPeriod, long vacanciesInPeriod, long gigsInPeriod, long offersInPeriod,
                            long ticketsInPeriod, List<Point> series) {
    }

    public record Point(String period, Map<String, Long> values) {
    }

    /**
     * Статистика сотрудника за период (ТЗ, п. 10).
     * errors — его записи, которые проверяющий вернул на исправление / отклонил / заблокировал;
     * complaints — жалобы пользователей на созданное им; quality — рейтинг качества 0–100 (null — мало данных).
     */
    public record StaffStats(Long adminId, String name, String email, Admin.AdminRole role, boolean active,
                             long resumesCreated, long vacanciesCreated, long vacanciesPublished, long gigsCreated,
                             long offersCreated, long companiesCreated,
                             long ticketsReplied, long ticketsResolved, Double avgFirstResponseMinutes, Double slaShare,
                             Double avgRating, long ratedTickets,
                             long moderationDecisions, long complaints, long errors,
                             long totalActions, long activeDays, Integer quality, String qualityParts) {
    }

    /** Активность одного сотрудника: действия по дням и последние ошибки */
    public record StaffActivity(Long adminId, List<DayCount> daily, List<ErrorRow> errors) {
    }

    public record DayCount(String day, long actions) {
    }

    public record ErrorRow(LocalDateTime at, String who, String action, String entityType, Long entityId, String summary) {
    }
}
