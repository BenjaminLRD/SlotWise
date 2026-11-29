package com.slotwise.analytics;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import com.slotwise.analytics.AnalyticsRepository.Scope;
import com.slotwise.analytics.ReportingPeriods.DateRange;

/**
 * Not a micro-benchmark: a realistic volume (50 resources, 150 000 reservations, 10 000 waitlist entries, a full
 * year) to check that the aggregation queries use the existing indexes, return in reasonable time, and keep
 * working in the database rather than in Java. Timings and plan summaries are printed for the build log; the
 * assertions are generous so the test is stable on slow machines.
 */
class AnalyticsPerformanceIT extends AnalyticsIntegrationTest {

    private static final int RESOURCES = 50;
    private static final int RESERVATIONS_PER_RESOURCE = 3000;

    @Autowired
    private NamedParameterJdbcTemplate named;

    private void seed() {
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < RESOURCES; i++) {
            String zone = i % 3 == 0 ? "Europe/Berlin" : i % 3 == 1 ? "America/New_York" : "UTC";
            ids.add(resource(orgA, "Resource " + String.format("%02d", i), i % 2 == 0 ? "Lab" : "Room", zone, "07:00", "21:00"));
        }
        // 3000 hourly 30-minute reservations per resource from 2029-02-01 (about 125 days), a few cancelled
        jdbc.update("""
                insert into reservations (organization_id, resource_id, user_id, starts_at, ends_at, status, cancelled_at,
                                          idempotency_key, request_fingerprint)
                select r.organization_id, r.id, ?, timestamptz '2029-02-01 00:00+00' + g * interval '1 hour',
                       timestamptz '2029-02-01 00:00+00' + g * interval '1 hour' + interval '30 minutes',
                       case when g % 10 = 0 then 'CANCELLED' else 'CONFIRMED' end,
                       case when g % 10 = 0 then now() end, gen_random_uuid()::text, 'x'
                from resources r cross join generate_series(0, ?) g where r.organization_id = ?
                """, memberA, RESERVATIONS_PER_RESOURCE - 1, orgA);
        jdbc.update("""
                insert into resource_maintenance (resource_id, starts_at, ends_at, reason)
                select r.id, timestamptz '2029-01-01 00:00+00' + m * interval '7 days' + interval '2 hours',
                       timestamptz '2029-01-01 00:00+00' + m * interval '7 days' + interval '4 hours', 'weekly'
                from resources r cross join generate_series(0, 40) m where r.organization_id = ?
                """, orgA);
        jdbc.update("""
                insert into waitlist_entries (organization_id, resource_id, user_id, starts_at, ends_at, status, closed_at,
                                              close_reason, created_at)
                select r.organization_id, r.id, ?, timestamptz '2030-06-01 00:00+00' + g * interval '1 hour',
                       timestamptz '2030-06-01 00:00+00' + g * interval '1 hour' + interval '1 hour', 'CANCELLED',
                       now(), 'CANCELLED_BY_USER', timestamptz '2029-01-01 00:00+00' + g * interval '10 minutes'
                from resources r cross join generate_series(0, 199) g where r.organization_id = ?
                """, memberA, orgA);
        jdbc.execute("analyze");
    }

    private static final String YEAR = "period=CUSTOM&from=2029-01-01&to=2029-12-31";

    @Test
    void aFullYearReportOverFiftyResourcesRunsInDatabaseTime() throws Exception {
        seed();
        assertThat(rowCount("reservations")).isEqualTo(RESOURCES * RESERVATIONS_PER_RESOURCE);

        for (String kind : new String[] { "reservations", "utilization", "waitlists", "maintenance", "overview" }) {
            long started = System.nanoTime();
            String json = orgReport(kind, YEAR);
            long millis = (System.nanoTime() - started) / 1_000_000;
            System.out.println("ANALYTICS PERF: " + kind + " (50 resources, 150k reservations, 365 days) took " + millis
                    + " ms, response " + json.length() / 1024 + " KiB");
            assertThat(millis).as(kind).isLessThan(30_000);
        }
        String overview = orgReport("overview", YEAR);
        assertThat(num(overview, "$.reservations.confirmed")).isEqualTo(RESOURCES * 2700);
        assertThat(num(overview, "$.reservations.cancelled")).isEqualTo(RESOURCES * 300);
        assertThat(num(overview, "$.reservations.cancellationRatePercent")).isEqualTo(10.0);
    }

    @Test
    void thePlansUseTheExistingIndexesAndNoSequentialScanOfReservations() {
        seed();
        Scope scope = new Scope(orgA, null, null, null);
        DateRange range = new DateRange(LocalDate.of(2029, 1, 1), LocalDate.of(2029, 12, 31));

        String statsPlan = plan(AnalyticsRepository.scopedCte(scope, true) + AnalyticsRepository.RESERVATION_STATS_SQL, scope, range);
        String dailyPlan = plan(AnalyticsRepository.scopedCte(scope, false) + AnalyticsRepository.DAILY_SQL, scope, range);

        System.out.println("ANALYTICS PLAN (reservation stats):\n" + summarize(statsPlan));
        System.out.println("ANALYTICS PLAN (daily utilization):\n" + summarize(dailyPlan));
        assertThat(statsPlan).as("per-resource window lookups use an index on reservations")
                .containsAnyOf("ix_reservations_resource_start", "ex_reservations_no_overlap", "ix_reservations_organization");
        assertThat(dailyPlan).as("overlap lookups use the GiST exclusion index").contains("ex_reservations_no_overlap");
        assertThat(dailyPlan).doesNotContain("Seq Scan on reservations");
    }

    private String plan(String sql, Scope scope, DateRange range) {
        List<String> rows = named.query("EXPLAIN (ANALYZE, BUFFERS) " + sql, AnalyticsRepository.params(scope, range),
                (rs, i) -> rs.getString(1));
        return String.join("\n", rows);
    }

    private static String summarize(String plan) {
        return plan.lines().filter(l -> l.contains("Index") || l.contains("Seq Scan") || l.contains("Execution Time")
                || l.contains("Planning Time")).map(l -> "    " + l.strip()).distinct().limit(14)
                .collect(java.util.stream.Collectors.joining("\n"));
    }
}
