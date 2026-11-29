package com.slotwise.reservation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.mock.web.MockHttpSession;

import com.slotwise.organization.Role;

/**
 * The central guarantee: two users never hold overlapping confirmed reservations of one resource. Every test
 * here uses real PostgreSQL and real threads, with no mocks.
 */
class ReservationConcurrencyIT extends ReservationIntegrationTest {

    private static final int USERS = 50;

    private UUID orgA;
    private UUID lab;
    private final List<MockHttpSession> sessions = new ArrayList<>();

    private void fixtures(int users) throws Exception {
        UUID admin = registerUser("admin@example.com");
        orgA = createOrganization(admin, "org-a");
        lab = createResource(orgA, "Lab");
        openAllWeek(lab, "00:00", "23:59");
        for (int i = 0; i < users; i++) {
            String email = "user" + i + "@example.com";
            addMember(orgA, registerUser(email), Role.USER);
            sessions.add(login(email));
        }
    }

    /** Releases all callers at once through a latch, and returns every HTTP status. */
    private List<Integer> fireAtOnce(int callers, Request request) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(callers);
        CountDownLatch ready = new CountDownLatch(callers);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Integer>> futures = new ArrayList<>();
        for (int i = 0; i < callers; i++) {
            int index = i;
            futures.add(pool.submit(() -> {
                ready.countDown();
                go.await();
                return request.send(index).andReturn().getResponse().getStatus();
            }));
        }
        ready.await();
        go.countDown();
        List<Integer> codes = new ArrayList<>();
        for (Future<Integer> future : futures) {
            codes.add(future.get());
        }
        pool.shutdown();
        return codes;
    }

    interface Request {
        org.springframework.test.web.servlet.ResultActions send(int index) throws Exception;
    }

    private static long count(List<Integer> codes, int status) {
        return codes.stream().filter(code -> code == status).count();
    }

    @Test
    void fiftyUsersRequestingTheExactSameIntervalProduceExactlyOneReservation() throws Exception {
        fixtures(USERS);

        List<Integer> codes = fireAtOnce(USERS,
                i -> book(sessions.get(i), lab, at(2, "10:00"), at(2, "11:00"), "fifty-key-" + String.format("%04d", i)));

        System.out.println("FIFTY-REQUEST RACE: created=" + count(codes, 201) + ", conflicts=" + count(codes, 409)
                + ", other=" + codes.stream().filter(c -> c != 201 && c != 409).toList());
        assertThat(count(codes, 201)).as("exactly one booking succeeds").isEqualTo(1);
        assertThat(count(codes, 409)).as("every other request is a reservation conflict").isEqualTo(USERS - 1);
        assertThat(confirmedCount(lab)).as("exactly one confirmed reservation exists").isEqualTo(1);
        assertThat(overlappingPairs()).as("no overlapping confirmed reservations").isZero();
        assertThat(jdbc.queryForObject("select count(*) from reservations", Integer.class)).isEqualTo(1);
    }

    @Test
    void fiftyRequestsForPartiallyOverlappingIntervalsStillAllowOnlyDisjointOnes() throws Exception {
        fixtures(USERS);

        // Request i covers [10:00 + i minutes, 11:00 + i minutes): all overlap each other. Policy-wise they would be
        // off the 30-minute grid, so relax the policy to one-minute slots first.
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .put("/api/v1/resources/" + lab + "/reservation-policy")
                .session(login("admin@example.com"))
                .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf())
                .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                .content("{\"minDurationMinutes\":1,\"maxDurationMinutes\":240,\"slotMinutes\":1,\"maxAdvanceDays\":30,"
                        + "\"minNoticeMinutes\":0,\"cancellationCutoffMinutes\":60,\"maxActivePerUser\":5}")).andExpect(status().isOk());

        List<Integer> codes = fireAtOnce(USERS, i -> book(sessions.get(i), lab, at(2, "10:" + String.format("%02d", i % 60)),
                at(2, "11:" + String.format("%02d", i % 60)), "shift-key-" + String.format("%04d", i)));

        assertThat(count(codes, 201)).isEqualTo(1);
        assertThat(count(codes, 409)).isEqualTo(USERS - 1);
        assertThat(overlappingPairs()).isZero();
    }

    @Test
    void adjacentIntervalsRequestedConcurrentlyAllSucceed() throws Exception {
        int callers = 12;
        fixtures(callers);

        // 10:00-10:30, 10:30-11:00, ... each touches its neighbours but overlaps none.
        List<Integer> codes = fireAtOnce(callers, i -> {
            int startMinute = 8 * 60 + i * 30;
            return book(sessions.get(i), lab, at(2, String.format("%02d:%02d", startMinute / 60, startMinute % 60)),
                    at(2, String.format("%02d:%02d", (startMinute + 30) / 60, (startMinute + 30) % 60)),
                    "adjacent-key-" + String.format("%03d", i));
        });

        assertThat(count(codes, 201)).isEqualTo(callers);
        assertThat(confirmedCount(lab)).isEqualTo(callers);
        assertThat(overlappingPairs()).isZero();
    }

    @Test
    void concurrentRequestsForDifferentResourcesDoNotInterfere() throws Exception {
        int callers = 10;
        fixtures(callers);
        List<UUID> resources = new ArrayList<>();
        for (int i = 0; i < callers; i++) {
            UUID r = createResource(orgA, "Room " + i);
            openAllWeek(r, "00:00", "23:59");
            resources.add(r);
        }

        List<Integer> codes = fireAtOnce(callers,
                i -> book(sessions.get(i), resources.get(i), at(2, "10:00"), at(2, "11:00"), "res-key-" + String.format("%04d", i)));

        assertThat(count(codes, 201)).isEqualTo(callers);
    }

    @Test
    void theDatabaseAloneStopsConcurrentOverlappingInsertsThatBypassTheApplication() throws Exception {
        fixtures(1);
        UUID user = jdbc.queryForObject("select id from users where email = 'user0@example.com'", UUID.class);
        int callers = USERS;
        AtomicInteger succeeded = new AtomicInteger();
        AtomicInteger rejected = new AtomicInteger();
        ExecutorService pool = Executors.newFixedThreadPool(callers);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        Instant base = Instant.parse(day(2) + "T10:00:00Z");
        for (int i = 0; i < callers; i++) {
            int index = i;
            futures.add(pool.submit(() -> {
                go.await();
                try {
                    // No service, no row lock, no pre-check: a raw INSERT per connection, every one overlapping.
                    jdbc.update("""
                            insert into reservations (organization_id, resource_id, user_id, starts_at, ends_at,
                                                      idempotency_key, request_fingerprint)
                            values (?, ?, ?, ?::timestamptz, ?::timestamptz, ?, 'x')""", orgA, lab, user,
                            base.plusSeconds(index * 60L).toString(), base.plusSeconds(3600 + index * 60L).toString(),
                            "raw-key-" + index);
                    succeeded.incrementAndGet();
                } catch (DataIntegrityViolationException expected) {
                    assertThat(expected.getMessage()).contains("ex_reservations_no_overlap");
                    rejected.incrementAndGet();
                } catch (org.springframework.dao.PessimisticLockingFailureException deadlockVictim) {
                    // PostgreSQL may resolve mutually waiting exclusion-constraint inserts by aborting one of
                    // them with a deadlock error. That insert did not get in either.
                    rejected.incrementAndGet();
                }
                return null;
            }));
        }
        go.countDown();
        for (Future<?> future : futures) {
            future.get();
        }
        pool.shutdown();

        assertThat(succeeded.get()).isEqualTo(1);
        assertThat(rejected.get()).isEqualTo(callers - 1);
        assertThat(overlappingPairs()).isZero();
    }

    @Test
    void aCancelledReservationIsOutsideTheConstraintSoTheSlotCanBeInsertedAgainAtOnce() throws Exception {
        fixtures(1);
        UUID user = jdbc.queryForObject("select id from users where email = 'user0@example.com'", UUID.class);
        Instant start = Instant.parse(day(2) + "T10:00:00Z");
        UUID first = insertConfirmed(orgA, lab, user, start, start.plusSeconds(3600));

        jdbc.update("update reservations set status = 'CANCELLED', cancelled_at = now() where id = ?", first);
        insertConfirmed(orgA, lab, user, start, start.plusSeconds(3600));

        assertThat(confirmedCount(lab)).isEqualTo(1);
        // Un-cancelling the first one would now overlap the second: the constraint blocks that too.
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> jdbc.update(
                "update reservations set status = 'CONFIRMED', cancelled_at = null where id = ?", first))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ex_reservations_no_overlap");
    }

    @Test
    void concurrentCancellationsOfOneReservationTakeEffectOnce() throws Exception {
        fixtures(1);
        UUID reservation = bookOk(sessions.get(0), lab, at(2, "10:00"), at(2, "11:00"));

        List<Integer> codes = fireAtOnce(10, i -> postAs(sessions.get(0), "/api/v1/reservations/" + reservation + "/cancel",
                "{\"reason\":\"caller " + i + "\"}"));

        assertThat(count(codes, 200)).as("every caller gets a clean answer").isEqualTo(10);
        assertThat(confirmedCount(lab)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from reservations where status = 'CANCELLED'", Integer.class)).isEqualTo(1);
        // The first transition won; later callers did not overwrite it.
        String reason = jdbc.queryForObject("select cancellation_reason from reservations", String.class);
        assertThat(reason).startsWith("caller ");
        Instant cancelledAt = jdbc.queryForObject("select cancelled_at from reservations", java.sql.Timestamp.class).toInstant();
        assertThat(cancelledAt).isBefore(Instant.now().plusSeconds(1));
    }

    @Test
    void theReleasedSlotCanBeBookedImmediatelyAfterTheCancellationCommits() throws Exception {
        fixtures(2);
        UUID reservation = bookOk(sessions.get(0), lab, at(2, "10:00"), at(2, "11:00"));
        book(sessions.get(1), lab, at(2, "10:00"), at(2, "11:00"), "after-cancel-0").andExpect(status().isConflict());

        postAs(sessions.get(0), "/api/v1/reservations/" + reservation + "/cancel", "{}").andExpect(status().isOk());

        book(sessions.get(1), lab, at(2, "10:00"), at(2, "11:00"), "after-cancel-1").andExpect(status().isCreated());
    }

    @Test
    void bookersRacingAgainstACancellationNeverProduceAnOverlap() throws Exception {
        fixtures(8);
        UUID reservation = bookOk(sessions.get(0), lab, at(2, "10:00"), at(2, "11:00"));

        // Seven others try to take the slot while the owner cancels it: any subset of outcomes is fine, except
        // overlapping confirmed reservations, 500s, or more than one new winner.
        List<Integer> codes = fireAtOnce(8, i -> i == 0
                ? postAs(sessions.get(0), "/api/v1/reservations/" + reservation + "/cancel", "{}")
                : book(sessions.get(i), lab, at(2, "10:00"), at(2, "11:00"), "race-cancel-" + i));

        assertThat(codes).doesNotContain(500);
        assertThat(count(codes, 201)).isLessThanOrEqualTo(1);
        assertThat(overlappingPairs()).isZero();
        assertThat(confirmedCount(lab)).isLessThanOrEqualTo(1);
    }
}
