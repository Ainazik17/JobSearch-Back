package job.search.kg.service.staff;

import job.search.kg.dto.staff.StaffDtos.*;
import job.search.kg.entity.Admin;
import job.search.kg.repo.AdminAuditRepository;
import job.search.kg.repo.AdminRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.*;

/**
 * Статистика работы операторов (ТЗ, п. 10): созданное, опубликованное, обращения, время ответа, жалобы, ошибки,
 * активность за период и рейтинг качества. Всё считается из общей базы и журнала действий.
 *
 * Рейтинг качества 0–100 — взвешенное среднее того, что есть у сотрудника за период:
 *   точность 40 (доля созданного без возврата на исправление / отклонения / блокировки),
 *   оценки пользователей в поддержке 30, ответ вовремя (в пределах SLA) 20, без жалоб на созданное 10.
 */
@Service
@RequiredArgsConstructor
public class StaffStatsService {

    /** Ошибка = проверяющий вернул / отклонил / заблокировал запись, созданную сотрудником */
    static final String ERROR_CONDITION = """
            (au.action IN ('REVIEW_FIX', 'REVIEW_REJECT', 'MODERATION_FIX', 'MODERATION_REJECT', 'MODERATION_BLOCK')
             OR (au.action IN ('RESUME_STATUS', 'VACANCY_STATUS', 'GIG_STATUS', 'SERVICE_STATUS', 'COMPANY_STATUS')
                 AND au.summary LIKE '%→ REJECTED%'))
            AND (au.admin_id IS NULL OR au.admin_id <> o.a)
            """;

    /** Кто из сотрудников создал запись */
    static final String OWNED = """
            owned AS (
                SELECT 'RESUME' t, id, created_by_admin_id a FROM resumes WHERE created_by_admin_id IS NOT NULL
                UNION ALL SELECT 'VACANCY', id, created_by_admin_id FROM vacancies WHERE created_by_admin_id IS NOT NULL
                UNION ALL SELECT 'GIG', id, created_by_admin_id FROM gigs WHERE created_by_admin_id IS NOT NULL
                UNION ALL SELECT 'SERVICE', id, created_by_admin_id FROM worker_offers WHERE created_by_admin_id IS NOT NULL
                UNION ALL SELECT 'COMPANY', id, created_by_admin_id FROM companies WHERE created_by_admin_id IS NOT NULL)
            """;

    private final AdminRepository adminRepository;
    private final AdminAuditRepository auditRepository;
    private final NamedParameterJdbcTemplate jdbc;

    @Autowired(required = false)
    private job.search.kg.service.settings.AppSettings appSettings;

    @Transactional(readOnly = true)
    public List<StaffStats> stats(Admin viewer, LocalDateTime from, LocalDateTime to) {
        MapSqlParameterSource p = period(from, to);
        int sla = appSettings == null ? 30 : appSettings.getInt("support.sla.first-response-minutes");
        p.addValue("sla", sla);

        Map<Long, Map<String, Long>> created = new HashMap<>();
        jdbc.query("""
                SELECT created_by_admin_id a, 'RESUME' k, COUNT(*) n FROM resumes WHERE created_by_admin_id IS NOT NULL AND created_at >= :from AND created_at < :to GROUP BY 1
                UNION ALL SELECT created_by_admin_id, 'VACANCY', COUNT(*) FROM vacancies WHERE created_by_admin_id IS NOT NULL AND created_at >= :from AND created_at < :to GROUP BY 1
                UNION ALL SELECT created_by_admin_id, 'VACANCY_PUBLISHED', COUNT(*) FROM vacancies WHERE created_by_admin_id IS NOT NULL AND published_at >= :from AND published_at < :to GROUP BY 1
                UNION ALL SELECT created_by_admin_id, 'GIG', COUNT(*) FROM gigs WHERE created_by_admin_id IS NOT NULL AND created_at >= :from AND created_at < :to GROUP BY 1
                UNION ALL SELECT created_by_admin_id, 'SERVICE', COUNT(*) FROM worker_offers WHERE created_by_admin_id IS NOT NULL AND created_at >= :from AND created_at < :to GROUP BY 1
                UNION ALL SELECT created_by_admin_id, 'COMPANY', COUNT(*) FROM companies WHERE created_by_admin_id IS NOT NULL AND created_at >= :from AND created_at < :to GROUP BY 1
                """, p, rs -> {
            created.computeIfAbsent(rs.getLong(1), k -> new HashMap<>()).put(rs.getString(2), rs.getLong(3));
        });

        Map<Long, Long> complaints = longMap("WITH " + OWNED + """
                SELECT o.a, COUNT(*) FROM complaints c JOIN moderation_cases m ON m.id = c.case_id
                JOIN owned o ON o.t = m.target_type AND o.id = m.target_id
                WHERE c.created_at >= :from AND c.created_at < :to GROUP BY o.a
                """, p);
        Map<Long, Long> errors = longMap("WITH " + OWNED + "SELECT o.a, COUNT(*) FROM admin_audit au JOIN owned o ON o.t = au.entity_type AND o.id = au.entity_id "
                + "WHERE au.created_at >= :from AND au.created_at < :to AND " + ERROR_CONDITION + " GROUP BY o.a", p);

        Map<Long, long[]> activity = new HashMap<>();
        jdbc.query("""
                SELECT admin_id, COUNT(*),
                       COUNT(DISTINCT CAST(created_at AS date)),
                       SUM(CASE WHEN action = 'SUPPORT_REPLY' THEN 1 ELSE 0 END),
                       SUM(CASE WHEN action = 'SUPPORT_STATUS' AND summary LIKE '%→ RESOLVED' THEN 1 ELSE 0 END),
                       SUM(CASE WHEN entity_type = 'MODERATION' AND action <> 'MODERATION_ESCALATE' OR action LIKE 'REVIEW\\_%' THEN 1 ELSE 0 END)
                FROM admin_audit WHERE admin_id IS NOT NULL AND created_at >= :from AND created_at < :to GROUP BY admin_id
                """, p, rs -> {
            activity.put(rs.getLong(1), new long[]{rs.getLong(2), rs.getLong(3), rs.getLong(4), rs.getLong(5), rs.getLong(6)});
        });

        Map<Long, double[]> support = new HashMap<>(); // [avg мин, доля вовремя (NaN), avg оценка (NaN), оценок]
        jdbc.query("""
                SELECT assigned_admin_id,
                       AVG(EXTRACT(EPOCH FROM (first_response_at - created_at)) / 60.0),
                       AVG(CASE WHEN first_response_at IS NULL THEN NULL
                                WHEN first_response_at - created_at <= make_interval(mins => :sla) THEN 1.0 ELSE 0.0 END),
                       AVG(rating), COUNT(rating)
                FROM support_tickets WHERE assigned_admin_id IS NOT NULL AND created_at >= :from AND created_at < :to
                GROUP BY assigned_admin_id
                """, p, rs -> {
            support.put(rs.getLong(1), new double[]{num(rs.getObject(2)), num(rs.getObject(3)), num(rs.getObject(4)), rs.getLong(5)});
        });

        boolean all = StaffAccess.has(viewer, "staff.stats");
        return adminRepository.findAll().stream()
                .filter(a -> all || a.getId().equals(viewer.getId()))
                .map(a -> {
                    Map<String, Long> c = created.getOrDefault(a.getId(), Map.of());
                    long[] act = activity.getOrDefault(a.getId(), new long[5]);
                    double[] sup = support.getOrDefault(a.getId(), new double[]{Double.NaN, Double.NaN, Double.NaN, 0});
                    long createdTotal = c.getOrDefault("RESUME", 0L) + c.getOrDefault("VACANCY", 0L) + c.getOrDefault("GIG", 0L)
                            + c.getOrDefault("SERVICE", 0L) + c.getOrDefault("COMPANY", 0L);
                    long err = errors.getOrDefault(a.getId(), 0L);
                    long compl = complaints.getOrDefault(a.getId(), 0L);
                    Quality q = quality(createdTotal, err, compl, sup[2], (long) sup[3], sup[1]);
                    return new StaffStats(a.getId(), a.getName(), a.getEmail(), a.getRole(), Boolean.TRUE.equals(a.getIsActive()),
                            c.getOrDefault("RESUME", 0L), c.getOrDefault("VACANCY", 0L), c.getOrDefault("VACANCY_PUBLISHED", 0L),
                            c.getOrDefault("GIG", 0L), c.getOrDefault("SERVICE", 0L), c.getOrDefault("COMPANY", 0L),
                            act[2], act[3], round(sup[0]), share(sup[1]), round(sup[2]), (long) sup[3],
                            act[4], compl, err, act[0], act[1], q.score(), q.parts());
                })
                .sorted(Comparator.comparingLong(StaffStats::totalActions).reversed())
                .toList();
    }

    /** Действия по дням и последние ошибки одного сотрудника (себя — всегда, других — с правом staff.stats) */
    @Transactional(readOnly = true)
    public StaffActivity activity(Admin viewer, Long adminId, LocalDateTime from, LocalDateTime to) {
        if (!viewer.getId().equals(adminId) && !StaffAccess.has(viewer, "staff.stats")) {
            throw new AccessDeniedException("Можно смотреть только свою статистику");
        }
        MapSqlParameterSource p = period(from, to).addValue("admin", adminId);
        List<DayCount> daily = jdbc.query("""
                SELECT to_char(CAST(created_at AS date), 'YYYY-MM-DD'), COUNT(*) FROM admin_audit
                WHERE admin_id = :admin AND created_at >= :from AND created_at < :to GROUP BY 1 ORDER BY 1
                """, p, (rs, i) -> new DayCount(rs.getString(1), rs.getLong(2)));
        List<ErrorRow> errs = jdbc.query("WITH " + OWNED + """
                SELECT au.created_at, au.admin_email, au.action, au.entity_type, au.entity_id, au.summary
                FROM admin_audit au JOIN owned o ON o.t = au.entity_type AND o.id = au.entity_id
                WHERE o.a = :admin AND au.created_at >= :from AND au.created_at < :to AND
                """ + ERROR_CONDITION + " ORDER BY au.created_at DESC LIMIT 30", p,
                (rs, i) -> new ErrorRow(rs.getTimestamp(1).toLocalDateTime(), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getObject(5) == null ? null : rs.getLong(5), rs.getString(6)));
        return new StaffActivity(adminId, daily, errs);
    }

    record Quality(Integer score, String parts) {
    }

    /** Рейтинг качества: взвешенное среднее доступных показателей (см. описание класса) */
    static Quality quality(long created, long errors, long complaints, double avgRating, long rated, double slaShare) {
        double sum = 0, weights = 0;
        List<String> parts = new ArrayList<>();
        if (created > 0) {
            double accuracy = 1 - Math.min(1.0, (double) errors / created);
            sum += 40 * accuracy;
            weights += 40;
            parts.add("точность " + Math.round(accuracy * 100) + "%");
            double clean = 1 - Math.min(1.0, (double) complaints / created);
            sum += 10 * clean;
            weights += 10;
            parts.add("жалоб " + complaints);
        }
        if (rated > 0 && !Double.isNaN(avgRating)) {
            sum += 30 * (avgRating / 5.0);
            weights += 30;
            parts.add("оценка " + Math.round(avgRating * 10) / 10.0);
        }
        if (!Double.isNaN(slaShare)) {
            sum += 20 * slaShare;
            weights += 20;
            parts.add("вовремя " + Math.round(slaShare * 100) + "%");
        }
        if (weights == 0) return new Quality(null, "мало данных за период");
        return new Quality((int) Math.round(100 * sum / weights), String.join(" · ", parts));
    }

    private Map<Long, Long> longMap(String sql, MapSqlParameterSource p) {
        Map<Long, Long> m = new HashMap<>();
        jdbc.query(sql, p, rs -> {
            m.put(rs.getLong(1), rs.getLong(2));
        });
        return m;
    }

    private static MapSqlParameterSource period(LocalDateTime from, LocalDateTime to) {
        LocalDateTime f = from != null ? from : LocalDateTime.now().minusDays(30);
        LocalDateTime t = to != null ? to : LocalDateTime.now().plusMinutes(1);
        return new MapSqlParameterSource().addValue("from", Timestamp.valueOf(f)).addValue("to", Timestamp.valueOf(t));
    }

    private static double num(Object o) {
        return o == null ? Double.NaN : ((Number) o).doubleValue();
    }

    private static Double round(double d) {
        return Double.isNaN(d) ? null : Math.round(d * 10) / 10.0;
    }

    private static Double share(double d) {
        return Double.isNaN(d) ? null : Math.round(d * 1000) / 1000.0;
    }
}
