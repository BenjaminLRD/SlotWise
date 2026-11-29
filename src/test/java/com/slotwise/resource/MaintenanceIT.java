package com.slotwise.resource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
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
import org.springframework.test.web.servlet.ResultActions;

import com.slotwise.organization.Role;

class MaintenanceIT extends ResourceIntegrationTest {

    private UUID alice, orgA, resource, otherResource;
    private MockHttpSession aliceS, daveS;
    private String url;

    @BeforeEach
    void fixtures() throws Exception {
        alice = registerUser("alice@example.com");
        UUID dave = registerUser("dave@example.com");
        orgA = createOrganization(alice, "org-a");
        addMember(orgA, dave, Role.USER);
        resource = createResource(orgA, "Lab", "Europe/Berlin");
        otherResource = createResource(orgA, "Other", "Europe/Berlin");
        aliceS = login("alice@example.com");
        daveS = login("dave@example.com");
        url = "/api/v1/resources/" + resource + "/maintenance";
    }

    private ResultActions create(String start, String end) throws Exception {
        return postAs(aliceS, url, json("start", start, "end", end, "reason", "Repainting"));
    }

    private int activeCount() {
        return jdbc.queryForObject("select count(*) from resource_maintenance where resource_id = ? and cancelled_at is null",
                Integer.class, resource);
    }

    @Test
    void localTimesAreInterpretedInTheResourcesTimeZone() throws Exception {
        create("2026-06-10T12:00", "2026-06-10T13:30").andExpect(status().isCreated())
                .andExpect(jsonPath("$.startsAt").value("2026-06-10T10:00:00Z")) // Berlin is UTC+2 in June
                .andExpect(jsonPath("$.endsAt").value("2026-06-10T11:30:00Z"))
                .andExpect(jsonPath("$.startsAtLocal").value("2026-06-10T12:00:00"))
                .andExpect(jsonPath("$.timeZone").value("Europe/Berlin"))
                .andExpect(jsonPath("$.reason").value("Repainting"))
                .andExpect(jsonPath("$.createdBy").value(alice.toString()))
                .andExpect(jsonPath("$.cancelledAt").doesNotExist());
        // Winter: the same local time is a different instant.
        create("2026-01-10T12:00", "2026-01-10T13:00").andExpect(status().isCreated())
                .andExpect(jsonPath("$.startsAt").value("2026-01-10T11:00:00Z"));
    }

    @Test
    void anExplicitOffsetIsAnExactInstant() throws Exception {
        create("2026-06-10T12:00:00+05:00", "2026-06-10T13:00:00+05:00").andExpect(status().isCreated())
                .andExpect(jsonPath("$.startsAt").value("2026-06-10T07:00:00Z"))
                .andExpect(jsonPath("$.startsAtLocal").value("2026-06-10T09:00:00"));
    }

    @Test
    void theEndMustBeAfterTheStartAndTimesMustBeParsable() throws Exception {
        create("2026-06-10T13:00", "2026-06-10T12:00").andExpect(status().isUnprocessableEntity());
        create("2026-06-10T13:00", "2026-06-10T13:00").andExpect(status().isUnprocessableEntity());
        create("soon", "later").andExpect(status().isBadRequest());
        postAs(aliceS, url, json("start", "2026-06-10T12:00", "end", "2026-06-10T13:00", "reason", " ")).andExpect(status().isBadRequest());
        postAs(aliceS, url, "{}").andExpect(status().isBadRequest());

        assertThat(activeCount()).isZero();
    }

    @Test
    void aLocalTimeThatDoesNotExistBecauseOfTheClockChangeIsRejected() throws Exception {
        create("2026-03-29T02:30", "2026-03-29T05:00").andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.detail").value(containsString("does not exist")));
        // The correct equivalent works.
        create("2026-03-29T03:30", "2026-03-29T05:00").andExpect(status().isCreated());
    }

    @Test
    void overlappingPeriodsOfTheSameResourceAreRejected() throws Exception {
        create("2026-06-10T10:00", "2026-06-10T12:00").andExpect(status().isCreated());

        create("2026-06-10T11:00", "2026-06-10T13:00").andExpect(status().isConflict());   // partial, later
        create("2026-06-10T09:00", "2026-06-10T10:30").andExpect(status().isConflict());   // partial, earlier
        create("2026-06-10T10:30", "2026-06-10T11:00").andExpect(status().isConflict());   // contained
        create("2026-06-10T08:00", "2026-06-10T14:00").andExpect(status().isConflict());   // containing
        create("2026-06-10T10:00", "2026-06-10T12:00").andExpect(status().isConflict());   // identical

        assertThat(activeCount()).isEqualTo(1);
    }

    @Test
    void adjacentPeriodsAreAllowedBecauseIntervalsAreHalfOpen() throws Exception {
        create("2026-06-10T10:00", "2026-06-10T12:00").andExpect(status().isCreated());

        create("2026-06-10T12:00", "2026-06-10T13:00").andExpect(status().isCreated());
        create("2026-06-10T09:00", "2026-06-10T10:00").andExpect(status().isCreated());

        assertThat(activeCount()).isEqualTo(3);
    }

    @Test
    void theSamePeriodIsAllowedOnAnotherResource() throws Exception {
        create("2026-06-10T10:00", "2026-06-10T12:00").andExpect(status().isCreated());

        postAs(aliceS, "/api/v1/resources/" + otherResource + "/maintenance",
                json("start", "2026-06-10T10:00", "end", "2026-06-10T12:00", "reason", "x")).andExpect(status().isCreated());
    }

    @Test
    void periodsCanBeEditedWithoutConflictingWithThemselves() throws Exception {
        String id = com.jayway.jsonpath.JsonPath.read(create("2026-06-10T10:00", "2026-06-10T12:00").andReturn()
                .getResponse().getContentAsString(), "$.id");
        create("2026-06-10T14:00", "2026-06-10T15:00").andExpect(status().isCreated());

        patchAs(aliceS, url + "/" + id, json("end", "2026-06-10T12:30", "reason", "Longer job")).andExpect(status().isOk())
                .andExpect(jsonPath("$.endsAtLocal").value("2026-06-10T12:30:00")).andExpect(jsonPath("$.reason").value("Longer job"));
        patchAs(aliceS, url + "/" + id, json("end", "2026-06-10T14:30")).andExpect(status().isConflict());
        patchAs(aliceS, url + "/" + id, json("start", "2026-06-10T13:00")).andExpect(status().isUnprocessableEntity()); // start after end
        patchAs(aliceS, url + "/" + UUID.randomUUID(), json("reason", "x")).andExpect(status().isNotFound());
    }

    @Test
    void cancellingKeepsTheRecordFreesTheTimeAndHidesItFromTheDefaultList() throws Exception {
        String id = com.jayway.jsonpath.JsonPath.read(create("2026-06-10T10:00", "2026-06-10T12:00").andReturn()
                .getResponse().getContentAsString(), "$.id");

        deleteAs(aliceS, url + "/" + id).andExpect(status().isNoContent());

        getAs(aliceS, url).andExpect(jsonPath("$.content", hasSize(0)));
        getAs(aliceS, url + "?includeCancelled=true").andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.content[0].cancelledAt").exists());
        assertThat(jdbc.queryForObject("select count(*) from resource_maintenance", Integer.class)).isEqualTo(1);
        create("2026-06-10T10:00", "2026-06-10T12:00").andExpect(status().isCreated());   // time is free again
        deleteAs(aliceS, url + "/" + id).andExpect(status().isNotFound());                 // already cancelled
        patchAs(aliceS, url + "/" + id, json("reason", "x")).andExpect(status().isConflict());
    }

    @Test
    void theListIsNewestFirstPagedAndRestrictedToManagers() throws Exception {
        create("2026-06-12T10:00", "2026-06-12T11:00").andExpect(status().isCreated());
        create("2026-06-11T10:00", "2026-06-11T11:00").andExpect(status().isCreated());

        getAs(aliceS, url).andExpect(jsonPath("$.content[0].startsAtLocal").value("2026-06-12T10:00:00")) // newest first
                .andExpect(jsonPath("$.content[1].startsAtLocal").value("2026-06-11T10:00:00"));
        getAs(daveS, url).andExpect(status().isForbidden());
    }

    // ---- database-level protection ----------------------------------------------------------------

    @Test
    void thePostgresExclusionConstraintRejectsOverlapsWithoutAnyApplicationCode() {
        insert("2026-06-10T10:00:00Z", "2026-06-10T12:00:00Z", false);

        assertThatThrownBy(() -> insert("2026-06-10T11:00:00Z", "2026-06-10T13:00:00Z", false))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ex_resource_maintenance_no_overlap");
        assertThatThrownBy(() -> insert("2026-06-10T10:00:00Z", "2026-06-10T12:00:00Z", false))
                .isInstanceOf(DataIntegrityViolationException.class);
        // Half-open: touching is fine. Other resources and cancelled rows are exempt.
        insert("2026-06-10T12:00:00Z", "2026-06-10T13:00:00Z", false);
        insert("2026-06-10T11:00:00Z", "2026-06-10T11:30:00Z", true);
        jdbc.update("insert into resource_maintenance (resource_id, starts_at, ends_at, reason) values (?, ?::timestamptz, ?::timestamptz, 'x')",
                otherResource, "2026-06-10T10:00:00Z", "2026-06-10T12:00:00Z");
    }

    @Test
    void thePostgresCheckConstraintsRejectInvalidIntervalsAndBlankReasons() {
        assertThatThrownBy(() -> insert("2026-06-10T12:00:00Z", "2026-06-10T10:00:00Z", false))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_resource_maintenance_interval");
        assertThatThrownBy(() -> insert("2026-06-10T12:00:00Z", "2026-06-10T12:00:00Z", false))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("insert into resource_maintenance (resource_id, starts_at, ends_at, reason) values (?, now(), now() + interval '1 hour', '  ')", resource))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_resource_maintenance_reason");
    }

    @Test
    void maintenanceHistorySurvivesButCannotBeOrphanedByDeletingTheResource() throws Exception {
        create("2026-06-10T10:00", "2026-06-10T12:00").andExpect(status().isCreated());

        assertThatThrownBy(() -> jdbc.update("delete from resources where id = ?", resource))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(activeCount()).isEqualTo(1);
    }

    private void insert(String start, String end, boolean cancelled) {
        jdbc.update("insert into resource_maintenance (resource_id, starts_at, ends_at, reason, cancelled_at) "
                + "values (?, ?::timestamptz, ?::timestamptz, 'x', " + (cancelled ? "now()" : "null") + ")", resource, start, end);
    }

    // ---- concurrency ---------------------------------------------------------------------------------

    @Test
    void twoOverlappingMaintenanceRecordsCannotBeCreatedConcurrently() throws Exception {
        int writers = 8;
        List<MockHttpSession> sessions = new ArrayList<>();
        for (int i = 0; i < writers; i++) {
            sessions.add(login("alice@example.com"));
        }
        ExecutorService pool = Executors.newFixedThreadPool(writers);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Integer>> results = new ArrayList<>();
        for (int i = 0; i < writers; i++) {
            MockHttpSession session = sessions.get(i);
            // Every request overlaps every other one (all contain 10:30-11:00).
            String body = json("start", "2026-06-10T10:" + String.format("%02d", i) + ":00", "end",
                    "2026-06-10T11:" + String.format("%02d", i) + ":00", "reason", "Writer " + i);
            results.add(pool.submit(() -> {
                go.await();
                return postAs(session, url, body).andReturn().getResponse().getStatus();
            }));
        }
        go.countDown();
        int created = 0;
        int conflicts = 0;
        for (Future<Integer> result : results) {
            int code = result.get();
            if (code == 201) {
                created++;
            } else if (code == 409) {
                conflicts++;
            }
        }
        pool.shutdown();

        assertThat(created).as("exactly one overlapping writer wins").isEqualTo(1);
        assertThat(conflicts).isEqualTo(writers - 1);
        assertThat(activeCount()).isEqualTo(1);
    }

    @Test
    void theDatabaseAloneSerializesConcurrentOverlappingInserts() throws Exception {
        // Bypasses the service and its row lock entirely: only the exclusion constraint stands in the way.
        int writers = 8;
        ExecutorService pool = Executors.newFixedThreadPool(writers);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Boolean>> results = new ArrayList<>();
        for (int i = 0; i < writers; i++) {
            int offset = i;
            results.add(pool.submit(() -> {
                go.await();
                try {
                    insert(Instant.parse("2026-06-10T10:00:00Z").plusSeconds(offset * 60L).toString(),
                            Instant.parse("2026-06-10T12:00:00Z").plusSeconds(offset * 60L).toString(), false);
                    return true;
                } catch (DataIntegrityViolationException | org.springframework.dao.PessimisticLockingFailureException expected) {
                    // Rejected by the exclusion constraint, or chosen as the victim when PostgreSQL resolves
                    // mutually waiting inserts with a deadlock abort. Either way it did not get in.
                    return false;
                }
            }));
        }
        go.countDown();
        long succeeded = 0;
        for (Future<Boolean> result : results) {
            if (result.get()) {
                succeeded++;
            }
        }
        pool.shutdown();

        assertThat(succeeded).isEqualTo(1);
        assertThat(activeCount()).isEqualTo(1);
    }
}
