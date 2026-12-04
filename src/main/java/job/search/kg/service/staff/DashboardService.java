package job.search.kg.service.staff;

import job.search.kg.dto.staff.StaffDtos.Dashboard;
import job.search.kg.dto.staff.StaffDtos.Point;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * Dashboard (ТЗ, п. 2): счётчики платформы и активность по дням / неделям / месяцам.
 * Считает агрегатами в базе (count + date_trunc по индексам created_at), без загрузки записей в память.
 */
@Service
@RequiredArgsConstructor
public class DashboardService {

    public enum Bucket { DAY, WEEK, MONTH }

    /** Серии для графика: ключ → таблица */
    /** Зарегистрированные: без предварительных записей операторов и уже перенесённых */
    private static final String REGISTERED =
            "(select created_at from users where telegram_id > -7000000000000000000 and merged_into_user_id is null) r";

    private static final Map<String, String> SERIES = new LinkedHashMap<>();

    static {
        SERIES.put("registrations", REGISTERED);
        SERIES.put("resumes", "resumes");
        SERIES.put("vacancies", "vacancies");
        SERIES.put("gigs", "gigs");
        SERIES.put("offers", "worker_offers");
        SERIES.put("tickets", "support_tickets");
    }

    private final NamedParameterJdbcTemplate jdbc;

    @Transactional(readOnly = true)
    public Dashboard dashboard(LocalDateTime from, LocalDateTime to, Bucket bucket) {
        Bucket b = bucket == null ? Bucket.DAY : bucket;
        LocalDateTime t = to != null ? to : LocalDateTime.now();
        LocalDateTime f = from != null ? from : switch (b) {
            case DAY -> t.minusDays(30);
            case WEEK -> t.minusWeeks(12);
            case MONTH -> t.minusMonths(12);
        };
        MapSqlParameterSource p = new MapSqlParameterSource()
                .addValue("from", Timestamp.valueOf(f)).addValue("to", Timestamp.valueOf(t))
                .addValue("today", Timestamp.valueOf(LocalDate.now().atStartOfDay()))
                .addValue("now", Timestamp.valueOf(LocalDateTime.now()));

        long users = count("select count(*) from " + REGISTERED, p);
        long jobSeekers = count("select count(distinct user_id) from resumes where is_active", p);
        long employers = count("select count(*) from (select user_id from vacancies union select user_id from companies) e", p);
        long activeVacancies = count("select count(*) from vacancies where is_active", p);
        long activeGigs = count("select count(*) from gigs where is_active", p);
        long activeOffers = count("select count(*) from worker_offers where is_active", p);
        long activePro = count("select count(distinct user_id) from subscriptions where is_active and end_date > :now", p);
        long openTickets = count("select count(*) from support_tickets where status in ('NEW','IN_PROGRESS','WAITING_USER')", p);
        long newTickets = count("select count(*) from support_tickets where status = 'NEW'", p);
        long regToday = count("select count(*) from " + REGISTERED + " where created_at >= :today", p);

        Map<String, Long> inPeriod = new LinkedHashMap<>();
        for (var e : SERIES.entrySet()) {
            inPeriod.put(e.getKey(), count("select count(*) from " + e.getValue() + " where created_at >= :from and created_at < :to", p));
        }

        // Серии: date_trunc по выбранному шагу, пропуски заполняем нулями
        String unit = b.name().toLowerCase(Locale.ROOT);
        TreeMap<LocalDateTime, Map<String, Long>> grid = new TreeMap<>();
        for (LocalDateTime x = trunc(f, b); !x.isAfter(t); x = next(x, b)) grid.put(x, new LinkedHashMap<>());
        for (var e : SERIES.entrySet()) {
            String sql = "select date_trunc('" + unit + "', created_at) as k, count(*) as c from " + e.getValue() +
                    " where created_at >= :from and created_at < :to group by 1";
            jdbc.query(sql, p, rs -> {
                LocalDateTime k = rs.getTimestamp("k").toLocalDateTime();
                grid.computeIfAbsent(k, z -> new LinkedHashMap<>()).put(e.getKey(), rs.getLong("c"));
            });
        }
        DateTimeFormatter fmt = DateTimeFormatter.ofPattern(b == Bucket.MONTH ? "MM.yyyy" : "dd.MM");
        List<Point> series = new ArrayList<>();
        grid.forEach((k, v) -> {
            Map<String, Long> vals = new LinkedHashMap<>();
            SERIES.keySet().forEach(s -> vals.put(s, v.getOrDefault(s, 0L)));
            series.add(new Point(k.format(fmt), vals));
        });

        return new Dashboard(f, t, b.name(), users, jobSeekers, employers, activeVacancies, activeGigs, activeOffers,
                activePro, openTickets, newTickets, regToday, inPeriod.get("registrations"), inPeriod.get("resumes"),
                inPeriod.get("vacancies"), inPeriod.get("gigs"), inPeriod.get("offers"), inPeriod.get("tickets"), series);
    }

    private long count(String sql, MapSqlParameterSource p) {
        Long v = jdbc.queryForObject(sql, p, Long.class);
        return v == null ? 0 : v;
    }

    /** Как date_trunc в Postgres: неделя — с понедельника */
    static LocalDateTime trunc(LocalDateTime x, Bucket b) {
        LocalDate d = x.toLocalDate();
        return switch (b) {
            case DAY -> d.atStartOfDay();
            case WEEK -> d.minusDays(d.getDayOfWeek().getValue() - 1L).atStartOfDay();
            case MONTH -> d.withDayOfMonth(1).atStartOfDay();
        };
    }

    private static LocalDateTime next(LocalDateTime x, Bucket b) {
        return switch (b) {
            case DAY -> x.plusDays(1);
            case WEEK -> x.plusWeeks(1);
            case MONTH -> x.plusMonths(1);
        };
    }
}
