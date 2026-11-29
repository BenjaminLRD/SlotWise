package com.slotwise.analytics;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

import javax.sql.DataSource;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import com.slotwise.analytics.ReportingPeriods.DateRange;

/**
 * Read-only aggregation queries. Every metric is computed by PostgreSQL; Java only receives already aggregated rows
 * (one per resource, per day, per hour...), never reservations. Nothing here writes.
 *
 * <p>Every query starts from the same {@code scoped} CTE: the resources of <em>one organization</em>, optionally
 * restricted to an id list (a manager's assignments), one resource, or one category. That CTE is the tenant boundary,
 * and it also computes each resource's reporting window as exact instants,
 * {@code [from 00:00, to+1 00:00)} in <em>that resource's</em> IANA zone ({@code timestamp AT TIME ZONE zone}), so
 * every query is DST-correct without the JVM's default zone.
 */
@Repository
class AnalyticsRepository {

    /** Which resources a report covers. {@code resourceIds == null} means all of the organization's resources. */
    record Scope(UUID organizationId, List<UUID> resourceIds, UUID resourceId, String category) {

        boolean isEmpty() {
            return resourceIds != null && resourceIds.isEmpty();
        }
    }

    record ResourceInfo(UUID id, String name, String category, String timeZone, String status) {
    }

    record ReservationStat(UUID id, String name, String category, long confirmed, long cancelled, double confirmedSeconds) {
    }

    record TrendRow(LocalDate date, long confirmed, long cancelled) {
    }

    record SlotRow(int dayOfWeek, int hour, long count) {
    }

    record DailyRow(UUID id, String name, String category, String timeZone, LocalDate date, double operatingSeconds,
            double maintenanceSeconds, double reservedSeconds, double reservedInMaintenanceSeconds) {
    }

    record WaitlistStat(UUID id, String name, long total, long offered, long booked, long declined, long offerExpired,
            long ineligible, long cancelledByUser, long requestExpired, long waiting, long openOffers,
            double joinToOfferSeconds, double acceptSeconds) {
    }

    record MaintenanceStat(UUID id, String name, String category, long periods, double seconds) {
    }

    record MonthRow(String month, long periods, double seconds) {
    }

    record ReservationExportRow(UUID id, String resource, String category, String status, String startsLocal,
            String endsLocal, String timeZone, long durationMinutes) {
    }

    /**
     * A reservation that counts as a booking: CONFIRMED, or CANCELLED after having been a booking. Excluded: OFFERED
     * holds, and CANCELLED waitlist holds that were never accepted (declined or expired offers). A cancelled row is a
     * hold-only row when its idempotency key is the reserved {@code waitlist:} one and no waitlist entry became
     * BOOKED through it.
     */
    private static final String BOOKING_KIND = """
            (rv.status = 'CONFIRMED' OR (rv.status = 'CANCELLED' AND NOT (rv.idempotency_key LIKE 'waitlist:%'
                AND NOT EXISTS (SELECT 1 FROM waitlist_entries w0 WHERE w0.reservation_id = rv.id AND w0.status = 'BOOKED'))))
            """;

    private static final String IN_WINDOW = " rv.starts_at >= s.w_start AND rv.starts_at < s.w_end";

    private final NamedParameterJdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate streaming;

    AnalyticsRepository(NamedParameterJdbcTemplate jdbc, DataSource dataSource) {
        this.jdbc = jdbc;
        JdbcTemplate template = new JdbcTemplate(dataSource);
        template.setFetchSize(500); // a cursor inside the caller's transaction: exports never hold a whole result
        this.streaming = new NamedParameterJdbcTemplate(template);
    }

    // ---- scope ---------------------------------------------------------------------------------------

    static String scopedCte(Scope scope, boolean includeInactive) {
        StringBuilder sql = new StringBuilder("""
                WITH scoped AS (
                  SELECT r.id, r.name, r.category, r.time_zone, r.status,
                         (CAST(CAST(:from AS date) AS timestamp) AT TIME ZONE r.time_zone) AS w_start,
                         (CAST(CAST(:to AS date) + 1 AS timestamp) AT TIME ZONE r.time_zone) AS w_end
                  FROM resources r
                  WHERE r.organization_id = :org
                """);
        if (scope.resourceIds() != null) {
            sql.append("    AND r.id IN (:ids)\n");
        }
        if (scope.resourceId() != null) {
            sql.append("    AND r.id = :resourceId\n");
        }
        if (scope.category() != null) {
            sql.append("    AND lower(r.category) = lower(:category)\n");
        }
        if (!includeInactive) {
            sql.append("    AND r.status <> 'INACTIVE'\n");
        }
        return sql.append(")\n").toString();
    }

    static MapSqlParameterSource params(Scope scope, DateRange range) {
        MapSqlParameterSource params = new MapSqlParameterSource().addValue("org", scope.organizationId())
                .addValue("from", range.from().toString()).addValue("to", range.to().toString());
        if (scope.resourceIds() != null) {
            params.addValue("ids", scope.resourceIds());
        }
        if (scope.resourceId() != null) {
            params.addValue("resourceId", scope.resourceId());
        }
        if (scope.category() != null) {
            params.addValue("category", scope.category());
        }
        return params;
    }

    // ---- resources -----------------------------------------------------------------------------------

    List<ResourceInfo> resources(Scope scope, DateRange range, boolean includeInactive) {
        if (scope.isEmpty()) {
            return List.of();
        }
        return jdbc.query(scopedCte(scope, includeInactive)
                + "SELECT s.id, s.name, s.category, s.time_zone, s.status FROM scoped s ORDER BY s.name, s.id",
                params(scope, range), (rs, i) -> new ResourceInfo(rs.getObject("id", UUID.class), rs.getString("name"),
                        rs.getString("category"), rs.getString("time_zone"), rs.getString("status")));
    }

    // ---- reservations --------------------------------------------------------------------------------

    /** Counts and confirmed seconds per resource for bookings starting in each resource's window. */
    static final String RESERVATION_STATS_SQL = """
            SELECT s.id, s.name, s.category,
                   count(rv.id) FILTER (WHERE rv.status = 'CONFIRMED') AS confirmed,
                   count(rv.id) FILTER (WHERE rv.status = 'CANCELLED') AS cancelled,
                   COALESCE(sum(extract(epoch FROM rv.ends_at - rv.starts_at)) FILTER (WHERE rv.status = 'CONFIRMED'), 0) AS secs
            FROM scoped s
            LEFT JOIN reservations rv ON rv.resource_id = s.id AND rv.starts_at >= s.w_start AND rv.starts_at < s.w_end
              AND (rv.status = 'CONFIRMED' OR (rv.status = 'CANCELLED' AND NOT (rv.idempotency_key LIKE 'waitlist:%'
                  AND NOT EXISTS (SELECT 1 FROM waitlist_entries w0 WHERE w0.reservation_id = rv.id AND w0.status = 'BOOKED'))))
            GROUP BY s.id, s.name, s.category
            ORDER BY s.name, s.id
            """;

    List<ReservationStat> reservationStats(Scope scope, DateRange range) {
        if (scope.isEmpty()) {
            return List.of();
        }
        return jdbc.query(scopedCte(scope, true) + RESERVATION_STATS_SQL, params(scope, range),
                (rs, i) -> new ReservationStat(rs.getObject("id", UUID.class), rs.getString("name"),
                        rs.getString("category"), rs.getLong("confirmed"), rs.getLong("cancelled"), rs.getDouble("secs")));
    }

    /** Confirmed reservations that have not ended, over the scoped resources (not limited to the period). */
    long upcoming(Scope scope, DateRange range, Instant now) {
        if (scope.isEmpty()) {
            return 0;
        }
        Long count = jdbc.queryForObject(scopedCte(scope, true) + """
                SELECT count(*) FROM reservations rv JOIN scoped s ON s.id = rv.resource_id
                WHERE rv.status = 'CONFIRMED' AND rv.ends_at > :now
                """, params(scope, range).addValue("now", now.atOffset(ZoneOffset.UTC)), Long.class);
        return count == null ? 0 : count;
    }

    List<TrendRow> trend(Scope scope, DateRange range) {
        if (scope.isEmpty()) {
            return List.of();
        }
        return jdbc.query(scopedCte(scope, true) + """
                SELECT CAST(rv.starts_at AT TIME ZONE s.time_zone AS date) AS d,
                       count(*) FILTER (WHERE rv.status = 'CONFIRMED') AS confirmed,
                       count(*) FILTER (WHERE rv.status = 'CANCELLED') AS cancelled
                FROM scoped s JOIN reservations rv ON rv.resource_id = s.id AND """ + IN_WINDOW + " AND " + BOOKING_KIND + """
                GROUP BY d ORDER BY d
                """, params(scope, range), (rs, i) -> new TrendRow(rs.getObject("d", LocalDate.class),
                rs.getLong("confirmed"), rs.getLong("cancelled")));
    }

    /** Confirmed reservations by local ISO weekday (1 = Monday) and local start hour. */
    List<SlotRow> slots(Scope scope, DateRange range) {
        if (scope.isEmpty()) {
            return List.of();
        }
        return jdbc.query(scopedCte(scope, true) + """
                SELECT CAST(extract(isodow FROM rv.starts_at AT TIME ZONE s.time_zone) AS int) AS dow,
                       CAST(extract(hour FROM rv.starts_at AT TIME ZONE s.time_zone) AS int) AS hr,
                       count(*) AS n
                FROM scoped s JOIN reservations rv ON rv.resource_id = s.id AND """ + IN_WINDOW + """
                 AND rv.status = 'CONFIRMED'
                GROUP BY dow, hr ORDER BY dow, hr
                """, params(scope, range), (rs, i) -> new SlotRow(rs.getInt("dow"), rs.getInt("hr"), rs.getLong("n")));
    }

    // ---- utilization ---------------------------------------------------------------------------------

    /**
     * One row per resource and local day that has scheduled operating hours.
     *
     * <ul>
     *   <li>operating: the day's schedule intervals as exact instants ({@code date + time AT TIME ZONE zone}), so a
     *       DST day has its true elapsed length;</li>
     *   <li>maintenance: the overlap of non-cancelled maintenance periods with those intervals;</li>
     *   <li>reserved: the overlap of CONFIRMED reservations with those intervals, and how much of that lies inside
     *       maintenance (so usable-time reservations can be separated). Within one resource, schedule intervals,
     *       maintenance periods and confirmed reservations never overlap each other (database exclusion
     *       constraints), so the sums do not double count.</li>
     * </ul>
     */
    static final String DAILY_SQL = """
            , days AS (SELECT CAST(g AS date) AS d FROM generate_series(CAST(:from AS date), CAST(:to AS date), interval '1 day') g),
            ops AS (
              SELECT s.id, s.name, s.category, s.time_zone, days.d,
                     tstzrange((days.d + sc.opens_at) AT TIME ZONE s.time_zone,
                               (days.d + sc.closes_at) AT TIME ZONE s.time_zone, '[)') AS op
              FROM scoped s CROSS JOIN days
              JOIN resource_schedules sc ON sc.resource_id = s.id AND sc.day_of_week = CAST(extract(isodow FROM days.d) AS int)
            )
            SELECT o.id, o.name, o.category, o.time_zone, o.d,
                   sum(extract(epoch FROM upper(o.op) - lower(o.op))) AS operating_secs,
                   COALESCE(sum(m.secs), 0) AS maintenance_secs,
                   COALESCE(sum(r.secs), 0) AS reserved_secs,
                   COALESCE(sum(rm.secs), 0) AS reserved_in_maintenance_secs
            FROM ops o
            LEFT JOIN LATERAL (
              SELECT sum(extract(epoch FROM upper(i.x) - lower(i.x))) AS secs
              FROM (SELECT o.op * tstzrange(mt.starts_at, mt.ends_at, '[)') AS x
                    FROM resource_maintenance mt
                    WHERE mt.resource_id = o.id AND mt.cancelled_at IS NULL
                      AND tstzrange(mt.starts_at, mt.ends_at, '[)') && o.op) i
            ) m ON true
            LEFT JOIN LATERAL (
              SELECT sum(extract(epoch FROM upper(i.x) - lower(i.x))) AS secs
              FROM (SELECT o.op * tstzrange(rv.starts_at, rv.ends_at, '[)') AS x
                    FROM reservations rv
                    WHERE rv.resource_id = o.id AND rv.status = 'CONFIRMED'
                      AND tstzrange(rv.starts_at, rv.ends_at, '[)') && o.op) i
            ) r ON true
            LEFT JOIN LATERAL (
              SELECT sum(extract(epoch FROM upper(j.y) - lower(j.y))) AS secs
              FROM (SELECT (o.op * tstzrange(rv.starts_at, rv.ends_at, '[)')) * tstzrange(mt.starts_at, mt.ends_at, '[)') AS y
                    FROM reservations rv
                    JOIN resource_maintenance mt ON mt.resource_id = rv.resource_id AND mt.cancelled_at IS NULL
                    WHERE rv.resource_id = o.id AND rv.status = 'CONFIRMED'
                      AND tstzrange(rv.starts_at, rv.ends_at, '[)') && o.op
                      AND tstzrange(mt.starts_at, mt.ends_at, '[)') && o.op) j
            ) rm ON true
            GROUP BY o.id, o.name, o.category, o.time_zone, o.d
            ORDER BY o.name, o.id, o.d
            """;

    List<DailyRow> daily(Scope scope, DateRange range) {
        List<DailyRow> rows = new ArrayList<>();
        streamDaily(scope, range, rows::add, jdbc);
        return rows;
    }

    /** Streams the daily utilization rows (CSV export); keeps no result in memory. */
    void streamDaily(Scope scope, DateRange range, Consumer<DailyRow> sink) {
        streamDaily(scope, range, sink, streaming);
    }

    private void streamDaily(Scope scope, DateRange range, Consumer<DailyRow> sink, NamedParameterJdbcTemplate template) {
        if (scope.isEmpty()) {
            return;
        }
        template.query(scopedCte(scope, false) + DAILY_SQL, params(scope, range), rs -> {
            sink.accept(new DailyRow(rs.getObject("id", UUID.class), rs.getString("name"), rs.getString("category"),
                    rs.getString("time_zone"), rs.getObject("d", LocalDate.class), rs.getDouble("operating_secs"),
                    rs.getDouble("maintenance_secs"), rs.getDouble("reserved_secs"),
                    rs.getDouble("reserved_in_maintenance_secs")));
        });
    }

    // ---- waitlists -----------------------------------------------------------------------------------

    /** The cohort of waitlist entries created in the period, per resource. */
    List<WaitlistStat> waitlistStats(Scope scope, DateRange range) {
        if (scope.isEmpty()) {
            return List.of();
        }
        return jdbc.query(scopedCte(scope, true) + """
                SELECT s.id, s.name,
                  count(w.id) AS total,
                  count(w.id) FILTER (WHERE w.offered_at IS NOT NULL) AS offered,
                  count(w.id) FILTER (WHERE w.status = 'BOOKED') AS booked,
                  count(w.id) FILTER (WHERE w.status = 'CANCELLED' AND w.close_reason = 'DECLINED') AS declined,
                  count(w.id) FILTER (WHERE w.status = 'EXPIRED' AND w.close_reason = 'OFFER_EXPIRED') AS offer_expired,
                  count(w.id) FILTER (WHERE w.status = 'INELIGIBLE') AS ineligible,
                  count(w.id) FILTER (WHERE w.status = 'CANCELLED' AND w.close_reason = 'CANCELLED_BY_USER') AS cancelled_by_user,
                  count(w.id) FILTER (WHERE w.status = 'EXPIRED' AND w.close_reason = 'START_PASSED') AS request_expired,
                  count(w.id) FILTER (WHERE w.status = 'WAITING') AS waiting,
                  count(w.id) FILTER (WHERE w.status = 'OFFERED') AS open_offers,
                  COALESCE(sum(extract(epoch FROM w.offered_at - w.created_at)) FILTER (WHERE w.offered_at IS NOT NULL), 0) AS to_offer,
                  COALESCE(sum(extract(epoch FROM w.closed_at - w.offered_at)) FILTER (WHERE w.status = 'BOOKED'), 0) AS to_accept
                FROM scoped s
                LEFT JOIN waitlist_entries w ON w.resource_id = s.id AND w.created_at >= s.w_start AND w.created_at < s.w_end
                GROUP BY s.id, s.name
                ORDER BY s.name, s.id
                """, params(scope, range), (rs, i) -> new WaitlistStat(rs.getObject("id", UUID.class), rs.getString("name"),
                rs.getLong("total"), rs.getLong("offered"), rs.getLong("booked"), rs.getLong("declined"),
                rs.getLong("offer_expired"), rs.getLong("ineligible"), rs.getLong("cancelled_by_user"),
                rs.getLong("request_expired"), rs.getLong("waiting"), rs.getLong("open_offers"),
                rs.getDouble("to_offer"), rs.getDouble("to_accept")));
    }

    /** Entries waiting right now (live, not limited to the period). */
    long currentlyWaiting(Scope scope, DateRange range) {
        if (scope.isEmpty()) {
            return 0;
        }
        Long count = jdbc.queryForObject(scopedCte(scope, true) + """
                SELECT count(*) FROM waitlist_entries w JOIN scoped s ON s.id = w.resource_id WHERE w.status = 'WAITING'
                """, params(scope, range), Long.class);
        return count == null ? 0 : count;
    }

    // ---- maintenance ---------------------------------------------------------------------------------

    /** Non-cancelled maintenance periods overlapping the period, clipped to it (per resource zone). */
    List<MaintenanceStat> maintenanceStats(Scope scope, DateRange range) {
        if (scope.isEmpty()) {
            return List.of();
        }
        return jdbc.query(scopedCte(scope, true) + """
                SELECT s.id, s.name, s.category, count(x.id) AS periods,
                       COALESCE(sum(extract(epoch FROM upper(x.c) - lower(x.c))), 0) AS secs
                FROM scoped s
                LEFT JOIN LATERAL (
                  SELECT mt.id, tstzrange(mt.starts_at, mt.ends_at, '[)') * tstzrange(s.w_start, s.w_end, '[)') AS c
                  FROM resource_maintenance mt
                  WHERE mt.resource_id = s.id AND mt.cancelled_at IS NULL
                    AND tstzrange(mt.starts_at, mt.ends_at, '[)') && tstzrange(s.w_start, s.w_end, '[)')
                ) x ON true
                GROUP BY s.id, s.name, s.category
                ORDER BY s.name, s.id
                """, params(scope, range), (rs, i) -> new MaintenanceStat(rs.getObject("id", UUID.class),
                rs.getString("name"), rs.getString("category"), rs.getLong("periods"), rs.getDouble("secs")));
    }

    /** The same periods bucketed by the local month in which they start (or in which the period begins). */
    List<MonthRow> maintenanceMonths(Scope scope, DateRange range) {
        if (scope.isEmpty()) {
            return List.of();
        }
        return jdbc.query(scopedCte(scope, true) + """
                SELECT to_char(GREATEST(mt.starts_at, s.w_start) AT TIME ZONE s.time_zone, 'YYYY-MM') AS month,
                       count(*) AS periods,
                       COALESCE(sum(extract(epoch FROM upper(c.x) - lower(c.x))), 0) AS secs
                FROM scoped s
                JOIN resource_maintenance mt ON mt.resource_id = s.id AND mt.cancelled_at IS NULL
                 AND tstzrange(mt.starts_at, mt.ends_at, '[)') && tstzrange(s.w_start, s.w_end, '[)')
                CROSS JOIN LATERAL (SELECT tstzrange(mt.starts_at, mt.ends_at, '[)') * tstzrange(s.w_start, s.w_end, '[)') AS x) c
                GROUP BY month ORDER BY month
                """, params(scope, range), (rs, i) -> new MonthRow(rs.getString("month"), rs.getLong("periods"),
                rs.getDouble("secs")));
    }

    // ---- export --------------------------------------------------------------------------------------

    /** Streams the bookings of the period (no user data), earliest first. */
    void streamReservations(Scope scope, DateRange range, Consumer<ReservationExportRow> sink) {
        if (scope.isEmpty()) {
            return;
        }
        streaming.query(scopedCte(scope, true) + """
                SELECT rv.id, s.name, s.category, rv.status, s.time_zone,
                       to_char(rv.starts_at AT TIME ZONE s.time_zone, 'YYYY-MM-DD HH24:MI') AS starts_local,
                       to_char(rv.ends_at AT TIME ZONE s.time_zone, 'YYYY-MM-DD HH24:MI') AS ends_local,
                       CAST(extract(epoch FROM rv.ends_at - rv.starts_at) / 60 AS bigint) AS minutes
                FROM scoped s JOIN reservations rv ON rv.resource_id = s.id AND """ + IN_WINDOW + " AND " + BOOKING_KIND + """
                ORDER BY rv.starts_at, rv.id
                """, params(scope, range), rs -> {
            sink.accept(new ReservationExportRow(rs.getObject("id", UUID.class), rs.getString("name"),
                    rs.getString("category"), rs.getString("status"), rs.getString("starts_local"),
                    rs.getString("ends_local"), rs.getString("time_zone"), rs.getLong("minutes")));
        });
    }
}
