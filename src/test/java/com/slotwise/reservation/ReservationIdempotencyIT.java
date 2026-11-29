package com.slotwise.reservation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.mock.web.MockHttpSession;

import com.jayway.jsonpath.JsonPath;
import com.slotwise.organization.Role;

class ReservationIdempotencyIT extends ReservationIntegrationTest {

    private UUID alice, bob, carol, orgA, lab;
    private MockHttpSession aliceS, bobS, carolS;

    @BeforeEach
    void fixtures() throws Exception {
        alice = registerUser("alice@example.com");
        bob = registerUser("bob@example.com");
        carol = registerUser("carol@example.com");
        orgA = createOrganization(alice, "org-a");
        addMember(orgA, bob, Role.USER);
        addMember(orgA, carol, Role.USER);
        lab = createResource(orgA, "Lab");
        openAllWeek(lab, "00:00", "23:59");
        aliceS = login("alice@example.com");
        bobS = login("bob@example.com");
        carolS = login("carol@example.com");
    }

    private int total() {
        return jdbc.queryForObject("select count(*) from reservations", Integer.class);
    }

    @Test
    void aRetryWithTheSameKeyAndRequestReturnsTheOriginalReservation() throws Exception {
        String body = book(bobS, lab, at(2, "10:00"), at(2, "11:00"), "retry-key-0001").andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(body, "$.id");

        book(bobS, lab, at(2, "10:00"), at(2, "11:00"), "retry-key-0001").andExpect(status().isOk())
                .andExpect(header().string("Idempotency-Replayed", "true")).andExpect(jsonPath("$.id").value(id));
        book(bobS, lab, at(2, "10:00"), at(2, "11:00"), "retry-key-0001").andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id));

        assertThat(total()).isEqualTo(1);
    }

    @Test
    void theSameMomentWrittenDifferentlyIsTheSameRequest() throws Exception {
        String id = JsonPath.read(book(bobS, lab, at(2, "10:00"), at(2, "11:00"), "retry-key-0002").andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(), "$.id");

        // The resource is in UTC, so an explicit Z offset names the identical instants.
        book(bobS, lab, at(2, "10:00") + ":00Z", at(2, "11:00") + ":00Z", "retry-key-0002").andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id));
    }

    @Test
    void theSameKeyWithADifferentRequestIsRejected() throws Exception {
        book(bobS, lab, at(2, "10:00"), at(2, "11:00"), "retry-key-0003").andExpect(status().isCreated());

        book(bobS, lab, at(2, "12:00"), at(2, "13:00"), "retry-key-0003").andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(containsString("Idempotency-Key")));
        book(bobS, lab, at(2, "10:00"), at(2, "11:30"), "retry-key-0003").andExpect(status().isConflict());
        UUID other = createResource(orgA, "Other");
        openAllWeek(other, "00:00", "23:59");
        book(bobS, other, at(2, "10:00"), at(2, "11:00"), "retry-key-0003").andExpect(status().isConflict());

        assertThat(total()).isEqualTo(1);
    }

    @Test
    void keysAreScopedToTheUser() throws Exception {
        book(bobS, lab, at(2, "10:00"), at(2, "11:00"), "shared-key-001").andExpect(status().isCreated());

        book(carolS, lab, at(2, "12:00"), at(2, "13:00"), "shared-key-001").andExpect(status().isCreated());   // independent
        book(carolS, lab, at(2, "10:00"), at(2, "11:00"), "shared-key-002").andExpect(status().isConflict()); // real conflict, not a replay

        assertThat(total()).isEqualTo(2);
    }

    @Test
    void aFailedBookingDoesNotConsumeItsKey() throws Exception {
        UUID blocker = bookOk(carolS, lab, at(2, "10:00"), at(2, "11:00"));

        book(bobS, lab, at(2, "10:00"), at(2, "11:00"), "failed-key-001").andExpect(status().isConflict());
        book(bobS, lab, at(2, "10:00"), at(2, "10:10"), "failed-key-002").andExpect(status().isUnprocessableEntity());
        assertThat(jdbc.queryForObject("select count(*) from reservations where user_id = ?", Integer.class, bob)).isZero();

        postAs(carolS, "/api/v1/reservations/" + blocker + "/cancel", "{}").andExpect(status().isOk());
        book(bobS, lab, at(2, "10:00"), at(2, "11:00"), "failed-key-001").andExpect(status().isCreated()); // same key, now valid
        book(bobS, lab, at(2, "12:00"), at(2, "13:00"), "failed-key-002").andExpect(status().isCreated()); // the 422'd key is free too
    }

    @Test
    void aRetryAfterCancellationStillReturnsTheOriginalRecord() throws Exception {
        String id = JsonPath.read(book(bobS, lab, at(2, "10:00"), at(2, "11:00"), "cancel-key-001").andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(), "$.id");
        postAs(bobS, "/api/v1/reservations/" + id + "/cancel", "{}").andExpect(status().isOk());

        // Documented behaviour: the key stays bound to the first reservation, even once cancelled, and a retry
        // never silently re-books. To book again, use a new key.
        book(bobS, lab, at(2, "10:00"), at(2, "11:00"), "cancel-key-001").andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id)).andExpect(jsonPath("$.status").value("CANCELLED"));
        assertThat(confirmedCount(lab)).isZero();
        book(bobS, lab, at(2, "10:00"), at(2, "11:00"), "cancel-key-002").andExpect(status().isCreated());
    }

    @Test
    void theDatabaseEnforcesKeyUniquenessPerUser() {
        UUID first = insertConfirmed(orgA, lab, bob, java.time.Instant.parse(day(2) + "T10:00:00Z"), java.time.Instant.parse(day(2) + "T11:00:00Z"));
        String key = jdbc.queryForObject("select idempotency_key from reservations where id = ?", String.class, first);

        assertThatThrownBy(() -> jdbc.update("""
                insert into reservations (organization_id, resource_id, user_id, starts_at, ends_at, idempotency_key, request_fingerprint)
                values (?, ?, ?, now() + interval '5 days', now() + interval '5 days 1 hour', ?, 'x')""", orgA, lab, bob, key))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("uq_reservations_user_idempotency");
        // another user may reuse the same key
        jdbc.update("""
                insert into reservations (organization_id, resource_id, user_id, starts_at, ends_at, idempotency_key, request_fingerprint)
                values (?, ?, ?, now() + interval '5 days', now() + interval '5 days 1 hour', ?, 'x')""", orgA, lab, carol, key);
    }

    // ---- concurrency --------------------------------------------------------------------------------------

    @Test
    void concurrentRequestsWithTheSameKeyAndPayloadCreateExactlyOneReservation() throws Exception {
        int clients = 12;
        List<Integer> codes = runConcurrently(clients, i -> book(bobS, lab, at(2, "10:00"), at(2, "11:00"), "same-key-race-1"));

        assertThat(codes.stream().filter(c -> c == 201).count()).as("one creator").isEqualTo(1);
        assertThat(codes.stream().filter(c -> c == 200).count()).as("everyone else gets the original").isEqualTo(clients - 1);
        assertThat(total()).isEqualTo(1);
    }

    @Test
    void concurrentRequestsWithTheSameKeyButDifferentPayloadsLetExactlyOneWin() throws Exception {
        int clients = 6;
        List<Integer> codes = runConcurrently(clients,
                i -> book(bobS, lab, at(2, String.format("%02d:00", 8 + i * 2)), at(2, String.format("%02d:00", 9 + i * 2)), "same-key-race-2"));

        assertThat(codes.stream().filter(c -> c == 201).count()).isEqualTo(1);
        assertThat(codes.stream().filter(c -> c == 409).count()).isEqualTo(clients - 1);
        assertThat(total()).isEqualTo(1);
    }

    @Test
    void concurrentRequestsWithTheSameKeyOnDifferentResourcesAreResolvedByTheDatabaseConstraint() throws Exception {
        // Different resources means different row locks, so nothing serializes these in the application:
        // the (user, key) unique constraint decides, and the loser is translated, not leaked.
        int clients = 6;
        List<UUID> resources = new ArrayList<>();
        for (int i = 0; i < clients; i++) {
            UUID r = createResource(orgA, "Race " + i);
            openAllWeek(r, "00:00", "23:59");
            resources.add(r);
        }
        List<Integer> codes = runConcurrently(clients, i -> book(bobS, resources.get(i), at(2, "10:00"), at(2, "11:00"), "same-key-race-3"));

        assertThat(codes.stream().filter(c -> c == 201).count()).isEqualTo(1);
        assertThat(codes.stream().filter(c -> c == 409).count()).isEqualTo(clients - 1);
        assertThat(codes).doesNotContain(500);
        assertThat(total()).isEqualTo(1);
    }

    interface Call {
        org.springframework.test.web.servlet.ResultActions run(int index) throws Exception;
    }

    private List<Integer> runConcurrently(int clients, Call call) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(clients);
        CountDownLatch ready = new CountDownLatch(clients);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Integer>> futures = new ArrayList<>();
        for (int i = 0; i < clients; i++) {
            int index = i;
            futures.add(pool.submit(() -> {
                ready.countDown();
                go.await();
                return call.run(index).andReturn().getResponse().getStatus();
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
}
