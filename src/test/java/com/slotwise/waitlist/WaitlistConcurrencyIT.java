package com.slotwise.waitlist;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;

import com.slotwise.organization.Role;

/**
 * The waitlist under real contention: real PostgreSQL, real threads, no mocks. Every test checks the final
 * database state, not just response codes. "Overlapping pairs" always means CONFIRMED or OFFERED rows.
 */
class WaitlistConcurrencyIT extends WaitlistIntegrationTest {

    private final String START = at(5, "10:00");
    private final String END = at(5, "11:00");

    /** Starts every task at the same instant and returns their results (exceptions become the result). */
    private <T> List<Object> fireAtOnce(List<Callable<T>> tasks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(tasks.size());
        CountDownLatch ready = new CountDownLatch(tasks.size());
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Object>> futures = new ArrayList<>();
        for (Callable<T> task : tasks) {
            futures.add(pool.submit(() -> {
                ready.countDown();
                go.await();
                try {
                    return task.call();
                } catch (Exception ex) {
                    return ex;
                }
            }));
        }
        ready.await();
        go.countDown();
        List<Object> results = new ArrayList<>();
        for (Future<Object> future : futures) {
            results.add(future.get());
        }
        pool.shutdown();
        return results;
    }

    private MockHttpSession member(String name) throws Exception {
        String email = name + "@wl.test";
        addMember(orgId, registerUser(email), Role.USER);
        return login(email);
    }

    private UUID userIdOf(String name) {
        return jdbc.queryForObject("select id from users where email = ?", UUID.class, name + "@wl.test");
    }

    private static long codes(List<Object> results, int status) {
        return results.stream().filter(r -> r instanceof Integer code && code == status).count();
    }

    private static void assertNoExceptions(List<Object> results) {
        assertThat(results.stream().filter(r -> r instanceof Exception).toList()).as("unexpected exceptions").isEmpty();
    }

    /** Waiting entry for a time that is actually free: what a missed promotion trigger would leave behind. */
    private UUID strandedWaiter(MockHttpSession waiter, String start, String end) throws Exception {
        UUID holder = bookOk(admin, resourceId, start, end);
        UUID entry = joinOk(waiter, start, end);
        jdbc.update("update reservations set status = 'CANCELLED', cancelled_at = now() where id = ?", holder);
        return entry;
    }

    // ---- 1. two workers, one entry ------------------------------------------------------------------------

    @Test
    void manyWorkersPromotingTheSameWaitingEntryCreateExactlyOneOffer() throws Exception {
        UUID entry = strandedWaiter(bob, START, END);

        List<Callable<Object>> tasks = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            tasks.add(() -> {
                operations.settleResource(resourceId);
                return 1;
            });
            tasks.add(() -> worker.runOnce());
        }
        List<Object> results = fireAtOnce(tasks);

        assertNoExceptions(results);
        assertThat(entryStatus(entry)).isEqualTo("OFFERED");
        assertThat(count("select count(*) from reservations where status = 'OFFERED'")).isEqualTo(1);
        assertThat(count("select count(*) from reservations where user_id = ?", bobId)).as("one hold, no duplicates").isEqualTo(1);
        assertThat(notifications(bobId, "WAITLIST_OFFER")).isEqualTo(1);
        assertThat(overlappingBlockingPairs()).isZero();
        System.out.println("PROMOTION RACE: 16 concurrent workers, offers created=1");
    }

    // ---- 2. acceptance racing expiry ----------------------------------------------------------------------

    @Test
    void acceptanceRacingExpiryAlwaysEndsInExactlyOneConsistentState() throws Exception {
        int rounds = 20;
        int booked = 0;
        int expired = 0;
        for (int round = 0; round < rounds; round++) {
            String start = at(6 + round, "10:00");
            String end = at(6 + round, "11:00");
            UUID holder = bookOk(alice, resourceId, start, end);
            MockHttpSession waiter = member("w" + round); // a fresh user each round: no reservation limit in the way
            UUID entry = joinOk(waiter, start, end);
            cancelReservation(alice, holder).andExpect(status().isOk()); // the waiter is offered
            UUID hold = holdOf(entry);
            // The offer runs out ~100 ms from now; acceptance and the worker both fire around that moment.
            jdbc.update("update reservations set offer_expires_at = now() + interval '100 milliseconds' where id = ?", hold);
            jdbc.update("update waitlist_entries set offer_expires_at = now() + interval '100 milliseconds' where id = ?", entry);

            List<Callable<Object>> tasks = new ArrayList<>();
            for (int i = 0; i < 3; i++) {
                tasks.add(() -> {
                    Thread.sleep(80 + ThreadLocalRandom.current().nextInt(50));
                    return accept(waiter, entry).andReturn().getResponse().getStatus();
                });
                tasks.add(() -> {
                    Thread.sleep(80 + ThreadLocalRandom.current().nextInt(50));
                    return worker.runOnce();
                });
            }
            List<Object> results = fireAtOnce(tasks);

            assertNoExceptions(results);
            String entryState = entryStatus(entry);
            String holdState = reservationStatus(hold);
            if (entryState.equals("BOOKED")) {
                booked++;
                assertThat(holdState).as("booked entry means confirmed reservation").isEqualTo("CONFIRMED");
                assertThat(codes(results, 410)).as("nobody was told the offer expired").isZero();
            } else {
                expired++;
                assertThat(entryState).isEqualTo("EXPIRED");
                assertThat(holdState).as("expired entry means released hold").isEqualTo("CANCELLED");
                assertThat(codes(results, 200)).as("nobody was told they booked").isZero();
            }
            assertThat(count("select count(*) from reservations where resource_id = ? and starts_at = ?::timestamptz and status in ('CONFIRMED','OFFERED')",
                    resourceId, start.replace("T", " ") + "+00")).isLessThanOrEqualTo(1);
        }
        assertThat(overlappingBlockingPairs()).isZero();
        System.out.println("ACCEPT-vs-EXPIRY RACE: rounds=" + rounds + ", booked=" + booked + ", expired=" + expired
                + ", inconsistent=0");
    }

    // ---- 3. overlapping waiters compete for freshly freed time -----------------------------------------------

    @Test
    void overlappingWaitersCompetingForFreedTimeNeverHoldOverlappingTime() throws Exception {
        List<MockHttpSession> users = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            users.add(member("u" + i));
        }
        UUID big = bookOk(admin, resourceId, at(5, "10:00"), at(5, "14:00"));
        List<UUID> entries = new ArrayList<>();
        for (int i = 0; i < 6; i++) { // a chain of overlapping 90 minute requests, each 30 minutes later
            int startMinutes = 10 * 60 + 30 * i;
            entries.add(joinOk(users.get(i), at(5, String.format("%02d:%02d", startMinutes / 60, startMinutes % 60)),
                    at(5, String.format("%02d:%02d", (startMinutes + 90) / 60, (startMinutes + 90) % 60))));
        }

        List<Callable<Object>> tasks = new ArrayList<>();
        tasks.add(() -> cancelReservation(admin, big).andReturn().getResponse().getStatus());
        for (int i = 0; i < 4; i++) {
            tasks.add(() -> worker.runOnce());
            tasks.add(() -> {
                operations.settleResource(resourceId);
                return 1;
            });
        }
        assertNoExceptions(fireAtOnce(tasks));

        // Greedy FIFO over a chain: entry 0 (10:00-11:30) is offered; 1 and 2 overlap it; 3 (11:30-13:00) does not.
        assertThat(overlappingBlockingPairs()).isZero();
        assertThat(entryStatus(entries.get(0))).isEqualTo("OFFERED");
        assertThat(entryStatus(entries.get(1))).isEqualTo("WAITING");
        assertThat(entryStatus(entries.get(2))).isEqualTo("WAITING");
        assertThat(entryStatus(entries.get(3))).isEqualTo("OFFERED");
        assertThat(entryStatus(entries.get(4))).isEqualTo("WAITING");
        assertThat(entryStatus(entries.get(5))).isEqualTo("WAITING");
        assertThat(count("select count(*) from reservations where status = 'OFFERED'")).isEqualTo(2);

        // Everyone declines concurrently with the workers until the queue is empty; the invariant holds throughout.
        for (int pass = 0; pass < 8; pass++) {
            List<Callable<Object>> declines = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                UUID entry = entries.get(i);
                MockHttpSession session = users.get(i);
                declines.add(() -> decline(session, entry).andReturn().getResponse().getStatus());
                declines.add(() -> worker.runOnce());
            }
            assertNoExceptions(fireAtOnce(declines));
            assertThat(overlappingBlockingPairs()).isZero();
        }
        // A waiting (not offered) entry cannot be declined (409), so finish by cancelling whatever is left.
        for (int i = 0; i < 6; i++) {
            cancelEntry(users.get(i), entries.get(i)).andExpect(status().isOk());
        }
        assertThat(count("select count(*) from waitlist_entries where status in ('WAITING','OFFERED')")).isZero();
        assertThat(count("select count(*) from reservations where status = 'OFFERED'")).isZero();
        System.out.println("OVERLAP RACE: 6 overlapping waiters, overlapping offers/bookings=0");
    }

    // ---- 4. a normal booking racing with promotion -----------------------------------------------------------

    @Test
    void ordinaryBookingsRacingWithPromotionNeverDoubleBookAndTheQueueWins() throws Exception {
        UUID entry = strandedWaiter(bob, START, END);
        List<MockHttpSession> bookers = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            bookers.add(member("racer" + i));
        }

        List<Callable<Object>> tasks = new ArrayList<>();
        for (int i = 0; i < bookers.size(); i++) {
            MockHttpSession session = bookers.get(i);
            String key = "race-key-" + i + "-" + UUID.randomUUID();
            tasks.add(() -> book(session, resourceId, START, END, key).andReturn().getResponse().getStatus());
        }
        tasks.add(() -> worker.runOnce());
        tasks.add(() -> worker.runOnce());
        List<Object> results = fireAtOnce(tasks);

        assertNoExceptions(results);
        assertThat(codes(results, 201)).as("nobody jumped the queue").isZero();
        assertThat(entryStatus(entry)).isEqualTo("OFFERED");
        assertThat(count("select count(*) from reservations where status in ('CONFIRMED','OFFERED') and starts_at = ?::timestamptz",
                START.replace("T", " ") + "+00")).isEqualTo(1);
        assertThat(overlappingBlockingPairs()).isZero();
        System.out.println("BOOKING-vs-PROMOTION RACE: 6 bookers + 2 workers, created=" + codes(results, 201) + ", conflicts=" + codes(results, 409));
    }

    @Test
    void aCancellationRacingWithBookingsPassesTheTimeToTheWaiterNotToTheBookers() throws Exception {
        UUID holder = bookOk(alice, resourceId, START, END);
        UUID entry = joinOk(bob, START, END);
        List<MockHttpSession> bookers = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            bookers.add(member("racer" + i));
        }

        List<Callable<Object>> tasks = new ArrayList<>();
        tasks.add(() -> cancelReservation(alice, holder).andReturn().getResponse().getStatus());
        for (int i = 0; i < bookers.size(); i++) {
            MockHttpSession session = bookers.get(i);
            String key = "cancel-race-" + i + "-" + UUID.randomUUID();
            tasks.add(() -> book(session, resourceId, START, END, key).andReturn().getResponse().getStatus());
        }
        List<Object> results = fireAtOnce(tasks);

        assertNoExceptions(results);
        assertThat(codes(results, 201)).isZero();
        assertThat(entryStatus(entry)).isEqualTo("OFFERED");
        assertThat(overlappingBlockingPairs()).isZero();
    }

    // ---- 5. concurrent joins ---------------------------------------------------------------------------------

    @Test
    void concurrentJoinsOfTheSameUserAndIntervalCreateOneActiveEntry() throws Exception {
        bookOk(alice, resourceId, START, END);

        List<Callable<Object>> tasks = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            tasks.add(() -> join(bob, resourceId, START, END).andReturn().getResponse().getStatus());
        }
        List<Object> results = fireAtOnce(tasks);

        assertNoExceptions(results);
        assertThat(codes(results, 201)).as("exactly one creation").isEqualTo(1);
        assertThat(codes(results, 200)).as("everyone else gets the same entry").isEqualTo(19);
        assertThat(count("select count(*) from waitlist_entries where user_id = ? and status in ('WAITING','OFFERED')", bobId))
                .isEqualTo(1);
        System.out.println("CONCURRENT JOINS: 20 requests, created=" + codes(results, 201) + ", replayed=" + codes(results, 200));
    }

    // ---- 6. FIFO under concurrent joins ----------------------------------------------------------------------

    @Test
    void concurrentJoinsGetDistinctStrictlyOrderedPositionsAndPromotionFollowsThem() throws Exception {
        UUID holder = bookOk(alice, resourceId, START, END);
        List<MockHttpSession> users = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            users.add(member("q" + i));
        }

        List<Callable<Object>> joins = new ArrayList<>();
        for (MockHttpSession session : users) {
            joins.add(() -> join(session, resourceId, START, END).andReturn().getResponse().getStatus());
        }
        List<Object> results = fireAtOnce(joins);
        assertNoExceptions(results);
        assertThat(codes(results, 201)).isEqualTo(8);
        assertThat(count("select count(distinct created_at) from waitlist_entries")).as("strictly ordered").isEqualTo(8);

        // Promote one at a time: each offer must go to the earliest remaining entry.
        cancelReservation(alice, holder).andExpect(status().isOk());
        List<UUID> expectedOrder = jdbc.queryForList("select id from waitlist_entries order by created_at, id", UUID.class);
        for (UUID expected : expectedOrder) {
            UUID offered = jdbc.queryForObject("select id from waitlist_entries where status = 'OFFERED'", UUID.class);
            assertThat(offered).isEqualTo(expected);
            UUID owner = jdbc.queryForObject("select user_id from waitlist_entries where id = ?", UUID.class, expected);
            MockHttpSession session = users.stream().filter(s -> {
                try {
                    return userIdFor(s).equals(owner);
                } catch (Exception e) {
                    return false;
                }
            }).findFirst().orElseThrow();
            decline(session, expected).andExpect(status().isOk());
        }
        assertThat(count("select count(*) from waitlist_entries where status = 'OFFERED'")).isZero();
        assertThat(count("select count(*) from waitlist_entries where status = 'CANCELLED'")).isEqualTo(8);
    }

    private UUID userIdFor(MockHttpSession session) throws Exception {
        String body = getAs(session, "/api/v1/users/me").andReturn().getResponse().getContentAsString();
        return UUID.fromString(com.jayway.jsonpath.JsonPath.read(body, "$.id"));
    }

    @Test
    void entriesWithTheSameCreationInstantAreOrderedByIdDeterministically() throws Exception {
        UUID holder = bookOk(alice, resourceId, START, END);
        UUID first = joinOk(bob, START, END);
        UUID second = joinOk(carol, START, END);
        jdbc.update("update waitlist_entries set created_at = '2030-01-01 00:00:00+00'"); // an exact tie
        UUID expectedWinner = first.compareTo(second) < 0 ? first : second;
        // (java.util.UUID.compareTo is signed; PostgreSQL's uuid ordering is unsigned bytes, so ask the database)
        expectedWinner = jdbc.queryForObject("select id from waitlist_entries order by created_at, id limit 1", UUID.class);

        cancelReservation(alice, holder).andExpect(status().isOk());

        assertThat(entryStatus(expectedWinner)).isEqualTo("OFFERED");
        assertThat(count("select count(*) from waitlist_entries where status = 'OFFERED'")).isEqualTo(1);
    }

    // ---- 7. unrelated resources ------------------------------------------------------------------------------

    @Test
    void unrelatedResourcesDoNotInterfereWithEachOther() throws Exception {
        UUID hall = createResource(orgId, "Hall");
        openAllWeek(hall, "00:00", "23:59");
        UUID labHolder = bookOk(alice, resourceId, START, END);
        UUID hallHolder = bookOk(alice, hall, START, END); // the same time on another resource is fine
        UUID labWaiter = joinOk(bob, START, END);
        UUID hallWaiter = UUID.fromString(com.jayway.jsonpath.JsonPath.read(
                join(carol, hall, START, END).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(),
                "$.id"));

        List<Callable<Object>> tasks = new ArrayList<>();
        tasks.add(() -> cancelReservation(alice, labHolder).andReturn().getResponse().getStatus());
        tasks.add(() -> cancelReservation(alice, hallHolder).andReturn().getResponse().getStatus());
        tasks.add(() -> worker.runOnce());
        tasks.add(() -> worker.runOnce());
        assertNoExceptions(fireAtOnce(tasks));

        assertThat(entryStatus(labWaiter)).isEqualTo("OFFERED");
        assertThat(entryStatus(hallWaiter)).isEqualTo("OFFERED");
        assertThat(count("select count(*) from reservations r join waitlist_entries e on e.reservation_id = r.id "
                + "where r.resource_id = e.resource_id")).isEqualTo(2);
        assertThat(count("select count(*) from reservations where status = 'OFFERED'")).isEqualTo(2);
        assertThat(overlappingBlockingPairs()).isZero();
    }

    // ---- the database is the last line of defence ---------------------------------------------------------------

    @Test
    void rawConcurrentInsertsOfConfirmedAndOfferedRowsAllowExactlyOneWinner() throws Exception {
        List<UUID> users = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            users.add(userIdOfNew("raw" + i));
        }
        List<Callable<Object>> tasks = new ArrayList<>();
        for (int i = 0; i < users.size(); i++) {
            UUID user = users.get(i);
            boolean offered = i % 2 == 0;
            String key = "raw-key-" + i + "-" + UUID.randomUUID();
            tasks.add(() -> {
                try {
                    jdbc.update("""
                            insert into reservations (organization_id, resource_id, user_id, starts_at, ends_at, status,
                                                      offer_expires_at, idempotency_key, request_fingerprint)
                            values (?, ?, ?, '2030-05-01 10:00+00', '2030-05-01 11:00+00', ?,
                                    case when ? then now() + interval '10 minutes' end, ?, 'x')
                            """, orgId, resourceId, user, offered ? "OFFERED" : "CONFIRMED", offered, key);
                    return 1;
                } catch (Exception rejected) {
                    return 0; // constraint violation or deadlock victim: both mean "not inserted"
                }
            });
        }
        List<Object> results = fireAtOnce(tasks);

        long winners = results.stream().filter(r -> Integer.valueOf(1).equals(r)).count();
        assertThat(winners).isEqualTo(1);
        assertThat(count("select count(*) from reservations where resource_id = ?", resourceId)).isEqualTo(1);
        assertThat(Collections.frequency(results, 0)).isEqualTo(11);
        System.out.println("RAW SQL RACE (confirmed + offered mixed): 12 inserts, winners=" + winners);
    }

    private UUID userIdOfNew(String name) {
        UUID id = registerUser(name + "@wl.test");
        addMember(orgId, id, Role.USER);
        return id;
    }
}
