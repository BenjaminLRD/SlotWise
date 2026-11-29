package com.slotwise.reservation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;

import com.slotwise.organization.Role;

/**
 * Bookings racing administrative changes of the same resource (new maintenance, status change). Booking, maintenance
 * and schedule changes all take the resource row lock first (SELECT ... FOR UPDATE), so they serialize instead of
 * deadlocking or double-spending the time: every call ends in a clean 2xx/4xx, never a 500, and once the change has
 * committed no further booking can slip into the closed time.
 */
class MaintenanceBookingRaceIT extends ReservationIntegrationTest {

    private static final int BOOKERS = 20;

    private UUID lab;
    private MockHttpSession admin;
    private final List<MockHttpSession> bookers = new ArrayList<>();

    @BeforeEach
    void fixtures() throws Exception {
        UUID adminId = registerUser("admin@example.com");
        UUID org = createOrganization(adminId, "org-a");
        lab = createResource(org, "Lab");
        openAllWeek(lab, "00:00", "23:59");
        admin = login("admin@example.com");
        for (int i = 0; i < BOOKERS; i++) {
            String email = "booker" + i + "@example.com";
            addMember(org, registerUser(email), Role.USER);
            bookers.add(login(email));
        }
    }

    /** Runs the admin action and every booker at the same instant; returns {adminStatus, bookerStatuses...}. */
    private List<Integer> race(Callable<Integer> adminAction) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(BOOKERS + 1);
        CountDownLatch ready = new CountDownLatch(BOOKERS + 1);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Integer>> results = new ArrayList<>();
        results.add(pool.submit(() -> { ready.countDown(); go.await(); return adminAction.call(); }));
        for (int i = 0; i < BOOKERS; i++) {
            int index = i;
            // six one-hour slots inside the window 10:00-16:00; several bookers compete for each
            String start = String.format("%02d:00", 10 + index % 6), end = String.format("%02d:00", 11 + index % 6);
            results.add(pool.submit(() -> {
                ready.countDown();
                go.await();
                return book(bookers.get(index), lab, at(2, start), at(2, end), "race-key-" + String.format("%04d", index))
                        .andReturn().getResponse().getStatus();
            }));
        }
        ready.await();
        go.countDown();
        List<Integer> codes = new ArrayList<>();
        for (Future<Integer> future : results) {
            codes.add(future.get());
        }
        pool.shutdown();
        return codes;
    }

    /** Reservations that overlap an active maintenance period of the resource: the inconsistent outcome this test hunts for. */
    private int reservationsInsideMaintenance() {
        return jdbc.queryForObject("""
                select count(*) from reservations r join resource_maintenance m
                  on m.resource_id = r.resource_id and m.cancelled_at is null
                 and r.status in ('CONFIRMED', 'OFFERED')
                 and tstzrange(r.starts_at, r.ends_at, '[)') && tstzrange(m.starts_at, m.ends_at, '[)')
                """, Integer.class);
    }

    @Test
    void bookingsRacingANewMaintenancePeriodNeverLeaveAReservationInsideMaintenance() throws Exception {
        int maintenanceWon = 0;
        int bookingsWon = 0;
        for (int round = 0; round < 6; round++) {
            jdbc.update("delete from reservations");
            jdbc.update("delete from resource_maintenance");
            List<Integer> codes = race(() -> mvc.perform(post("/api/v1/resources/" + lab + "/maintenance").session(admin).with(csrf())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(json("start", at(2, "10:00"), "end", at(2, "16:00"), "reason", "Floor works")))
                    .andReturn().getResponse().getStatus());
            List<Integer> bookerCodes = codes.subList(1, codes.size());

            assertThat(codes.get(0)).as("round " + round + ": the maintenance period is created, or refused because bookings got in first")
                    .isIn(201, 409);
            assertThat(bookerCodes).as("round " + round + ": every booking ends in created, conflict or rule violation, never a 5xx")
                    .allMatch(code -> code == 201 || code == 409 || code == 422);
            assertThat(overlappingPairs()).as("no overlapping confirmed reservations").isZero();
            assertThat(reservationsInsideMaintenance()).as("round " + round + ": no reservation inside an active maintenance period").isZero();

            if (codes.get(0) == 201) {
                maintenanceWon++;
                assertThat(bookerCodes).as("the period exists, so every booking that came after it was refused").doesNotContain(201);
                // the maintenance period has committed: nobody can book into it any more
                for (int hour = 10; hour < 16; hour++) {
                    book(bookers.get(0), lab, at(2, String.format("%02d:00", hour)), at(2, String.format("%02d:00", hour + 1)), "after-" + round + "-" + hour)
                            .andExpect(status().isUnprocessableEntity());
                }
            } else {
                bookingsWon++;
                assertThat(bookerCodes).as("the period was refused, so a reservation is in its way").contains(201);
                assertThat(jdbc.queryForObject("select count(*) from resource_maintenance", Integer.class)).isZero();
            }
        }
        System.out.println("MAINTENANCE RACE over 6 rounds: maintenance won " + maintenanceWon + ", bookings won " + bookingsWon);
    }

    @Test
    void bookingsRacingAStatusChangeToMaintenanceNeverFailWithAServerErrorAndNothingCanBeBookedAfterwards() throws Exception {
        List<Integer> codes = race(() -> mvc.perform(patch("/api/v1/resources/" + lab + "/status").session(admin).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(json("status", "UNDER_MAINTENANCE")))
                .andReturn().getResponse().getStatus());

        assertThat(codes.get(0)).as("the status change succeeds").isEqualTo(200);
        assertThat(codes.subList(1, codes.size())).allMatch(code -> code == 201 || code == 409 || code == 422);
        assertThat(overlappingPairs()).isZero();
        book(bookers.get(1), lab, at(3, "10:00"), at(3, "11:00"), "after-status").andExpect(status().isUnprocessableEntity());
    }
}
