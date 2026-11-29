package com.slotwise.reservation;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.ConnectionCallback;

/**
 * The overlap and range queries run inside the booking transaction while the resource row is locked, so their cost
 * matters. They are written with the range operator so that PostgreSQL can answer them from the GiST index behind
 * {@code ex_reservations_no_overlap}; the older {@code starts_at < :end AND ends_at > :start} form read every earlier
 * reservation of the resource (measured: 30,000 rows of history, 40-300 ms against under 1 ms). This test pins both the
 * semantics (half-open intervals, cancelled rows ignored, OFFERED holds counted) and the index usage.
 */
class ReservationOverlapQueryIT extends ReservationIntegrationTest {

    @Autowired
    private ReservationRepository repository;

    private UUID org;
    private UUID user;
    private UUID lab;

    @BeforeEach
    void fixtures() {
        user = registerUser("alice@example.com");
        org = createOrganization(user, "org-a");
        lab = createResource(org, "Lab");
    }

    private static Instant t(String hhmm) {
        return Instant.parse("2031-05-14T" + hhmm + ":00Z");
    }

    private long overlapping(String from, String to) {
        return repository.countOverlapping(lab, t(from), t(to));
    }

    @Test
    void intervalsAreHalfOpenSoAdjacentOnesDoNotOverlap() {
        insertConfirmed(org, lab, user, t("10:00"), t("11:00"));

        assertThat(overlapping("09:00", "10:00")).as("ends exactly when the reservation starts").isZero();
        assertThat(overlapping("11:00", "12:00")).as("starts exactly when the reservation ends").isZero();
        assertThat(overlapping("09:59", "10:01")).as("one minute either side").isEqualTo(1);
        assertThat(overlapping("10:00", "11:00")).as("identical").isEqualTo(1);
        assertThat(overlapping("10:15", "10:45")).as("contained").isEqualTo(1);
        assertThat(overlapping("09:00", "12:00")).as("containing").isEqualTo(1);
        assertThat(overlapping("10:30", "11:30")).as("overlapping the end").isEqualTo(1);
        assertThat(overlapping("09:30", "10:30")).as("overlapping the start").isEqualTo(1);
        assertThat(overlapping("08:00", "09:00")).as("before").isZero();
        assertThat(overlapping("12:00", "13:00")).as("after").isZero();
    }

    @Test
    void cancelledReservationsDoNotCountButOfferedHoldsDo() {
        UUID cancelled = insertConfirmed(org, lab, user, t("10:00"), t("11:00"));
        jdbc.update("update reservations set status = 'CANCELLED', cancelled_at = now() where id = ?", cancelled);
        assertThat(overlapping("10:00", "11:00")).as("a cancelled reservation blocks nothing").isZero();

        jdbc.update("""
                insert into reservations (organization_id, resource_id, user_id, starts_at, ends_at, status, offer_expires_at,
                                          idempotency_key, request_fingerprint)
                values (?, ?, ?, ?::timestamptz, ?::timestamptz, 'OFFERED', now() + interval '10 minutes', 'hold-key', 'fp')
                """, org, lab, user, t("12:00").toString(), t("13:00").toString());
        assertThat(overlapping("12:30", "12:45")).as("a pending offer holds its interval").isEqualTo(1);
    }

    @Test
    void otherResourcesAreNeverCounted() {
        UUID other = createResource(org, "Other lab");
        insertConfirmed(org, other, user, t("10:00"), t("11:00"));
        assertThat(overlapping("10:00", "11:00")).isZero();
    }

    @Test
    void theBlockingQueryReturnsTheSameReservationsInStartOrder() {
        insertConfirmed(org, lab, user, t("14:00"), t("15:00"));
        insertConfirmed(org, lab, user, t("10:00"), t("11:00"));
        UUID cancelled = insertConfirmed(org, lab, user, t("12:00"), t("13:00"));
        jdbc.update("update reservations set status = 'CANCELLED', cancelled_at = now() where id = ?", cancelled);

        List<Reservation> found = repository.findBlockingIntersecting(lab, t("09:00"), t("16:00"));
        assertThat(found).extracting(Reservation::getStartsAt).containsExactly(t("10:00"), t("14:00"));
        assertThat(repository.findBlockingIntersecting(lab, t("11:00"), t("14:00"))).as("touching ends do not intersect").isEmpty();
    }

    /**
     * The plan check runs the REAL queries: it reads the SQL out of the repository methods' {@code @Query} annotations, so a
     * rewrite of either method into a slow form (for example {@code starts_at < :end AND ends_at > :start}, which needs the
     * (resource, starts_at) btree and reads the whole history) makes this test fail. It asserts which index is used, not
     * an exact plan shape or cost.
     *
     * <p>Fixture: on a nearly empty, never-analysed table the planner's choice between the two indexes is a coin toss (this
     * test flaked for that reason), so the table gets realistic history first, built deterministically from a fixed series:
     * 20 resources x 150 back-to-back bookings, then {@code ANALYZE}. Everything is created inside this test (the base class
     * empties the tables before each test), so it does not depend on other tests or leftover rows.
     */
    @Test
    void theOverlapQueriesAreAnsweredFromTheExclusionConstraintsIndex() throws Exception {
        List<UUID> resourcesWithHistory = new java.util.ArrayList<>(List.of(lab));
        for (int i = 0; i < 19; i++) {
            resourcesWithHistory.add(createResource(org, "History " + i));
        }
        for (UUID resource : resourcesWithHistory) {
            jdbc.update("""
                    insert into reservations (organization_id, resource_id, user_id, starts_at, ends_at, status,
                                              idempotency_key, request_fingerprint)
                    select ?, ?, ?, timestamptz '2030-01-01 00:00+00' + g * interval '2 hours',
                           timestamptz '2030-01-01 01:00+00' + g * interval '2 hours', 'CONFIRMED', 'h-' || ?::text || '-' || g, 'fp'
                    from generate_series(1, 150) g
                    """, org, resource, user, resource.toString());
        }
        jdbc.execute("ANALYZE reservations");

        String[][] queries = { { "countOverlapping", ":start", ":end" }, { "findBlockingIntersecting", ":from", ":to" } };
        for (String[] query : queries) {
            String sql = repositoryQuery(query[0]).replace(":resourceId", "cast('" + lab + "' as uuid)")
                    .replace(query[1], "'2031-05-14T10:00:00Z'").replace(query[2], "'2031-05-14T11:00:00Z'");
            assertThat(sql).as("every named parameter of " + query[0] + " was substituted").doesNotContainPattern(":[A-Za-z]");
            String plan = explain(sql);
            assertThat(plan).as("plan of " + query[0]).contains("ex_reservations_no_overlap")
                    .doesNotContain("ix_reservations_resource_start");
        }
    }

    private static String repositoryQuery(String method) {
        for (java.lang.reflect.Method m : ReservationRepository.class.getDeclaredMethods()) {
            if (m.getName().equals(method)) {
                return m.getAnnotation(org.springframework.data.jpa.repository.Query.class).value();
            }
        }
        throw new IllegalStateException("no such repository method: " + method);
    }

    /** EXPLAIN with the sequential scan switched off for this one connection (restored afterwards, even on failure). */
    private String explain(String sql) {
        return jdbc.execute((ConnectionCallback<String>) connection -> {
            try (var statement = connection.createStatement()) {
                statement.execute("SET enable_seqscan = off");
                try {
                    StringBuilder text = new StringBuilder();
                    try (var rows = statement.executeQuery("EXPLAIN " + sql)) {
                        while (rows.next()) {
                            text.append(rows.getString(1)).append('\n');
                        }
                    }
                    return text.toString();
                } finally {
                    statement.execute("RESET enable_seqscan");
                }
            }
        });
    }
}
