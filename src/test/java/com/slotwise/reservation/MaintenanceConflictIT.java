package com.slotwise.reservation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.ResultActions;

import com.slotwise.organization.Role;

/**
 * Maintenance never cancels or moves a reservation. A maintenance period that would overlap a reservation (or a
 * waitlist offer on hold) that has not ended is refused with the time ranges in the way, for administrators and managers
 * alike, on create and on update, and without revealing who made the booking.
 */
class MaintenanceConflictIT extends ReservationIntegrationTest {

    private UUID orgId;
    private UUID lab;
    private UUID otherLab;
    private UUID bob;
    private MockHttpSession admin;
    private MockHttpSession manager;
    private MockHttpSession bobS;
    private MockHttpSession otherManager;
    private MockHttpSession member;
    private MockHttpSession outsider;
    private String maintenanceUrl;

    @BeforeEach
    void fixtures() throws Exception {
        UUID adminId = registerUser("admin@example.com");
        orgId = createOrganization(adminId, "org-a");
        bob = registerUser("bob.booker@example.com");
        addMember(orgId, bob, Role.USER);
        UUID managerId = registerUser("manager@example.com");
        addMember(orgId, managerId, Role.RESOURCE_MANAGER);
        UUID otherManagerId = registerUser("other.manager@example.com");
        addMember(orgId, otherManagerId, Role.RESOURCE_MANAGER);
        UUID memberId = registerUser("member@example.com");
        addMember(orgId, memberId, Role.USER);
        registerUser("outsider@example.com");
        lab = createResource(orgId, "Lab");
        otherLab = createResource(orgId, "Other lab");
        openAllWeek(lab, "00:00", "23:59");
        openAllWeek(otherLab, "00:00", "23:59");
        assign(orgId, lab, managerId);
        assign(orgId, otherLab, otherManagerId);
        admin = login("admin@example.com");
        manager = login("manager@example.com");
        otherManager = login("other.manager@example.com");
        bobS = login("bob.booker@example.com");
        member = login("member@example.com");
        outsider = login("outsider@example.com");
        maintenanceUrl = "/api/v1/resources/" + lab + "/maintenance";
    }

    private ResultActions schedule(MockHttpSession as, String start, String end) throws Exception {
        return postAs(as, maintenanceUrl, json("start", start, "end", end, "reason", "Floor works"));
    }

    private int activePeriods() {
        return jdbc.queryForObject("select count(*) from resource_maintenance where resource_id = ? and cancelled_at is null",
                Integer.class, lab);
    }

    private UUID book(String from, String to) throws Exception {
        return bookOk(bobS, lab, at(2, from), at(2, to));
    }

    // ---- allowed ---------------------------------------------------------------------------------------

    @Test
    void maintenanceWithNoReservationInTheWayIsScheduled() throws Exception {
        book("10:00", "11:00");

        schedule(admin, at(2, "12:00"), at(2, "13:00")).andExpect(status().isCreated());
        assertThat(activePeriods()).isEqualTo(1);
    }

    @Test
    void touchingTheBoundaryOfAReservationIsNotAConflict() throws Exception {
        book("10:00", "11:00");

        schedule(admin, at(2, "11:00"), at(2, "12:00")).andExpect(status().isCreated());  // starts exactly when it ends
        schedule(admin, at(2, "09:00"), at(2, "10:00")).andExpect(status().isCreated());  // ends exactly when it starts
        assertThat(activePeriods()).isEqualTo(2);
    }

    @Test
    void aCancelledReservationDoesNotBlockMaintenance() throws Exception {
        UUID id = book("10:00", "11:00");
        jdbc.update("update reservations set status = 'CANCELLED', cancelled_at = now() where id = ?", id);

        schedule(admin, at(2, "10:00"), at(2, "11:00")).andExpect(status().isCreated());
    }

    @Test
    void aReservationThatHasAlreadyEndedDoesNotBlockRecordingPastMaintenance() throws Exception {
        insertConfirmed(orgId, lab, bob, java.time.Instant.parse(day(-3) + "T10:00:00Z"), java.time.Instant.parse(day(-3) + "T11:00:00Z"));

        schedule(admin, at(-3, "09:00"), at(-3, "12:00")).andExpect(status().isCreated());
    }

    // ---- refused ---------------------------------------------------------------------------------------

    @Test
    void aReservationInTheWayRefusesTheMaintenanceWithItsTimeRangeAndCreatesNothing() throws Exception {
        UUID reservation = book("10:00", "11:00");

        schedule(admin, at(2, "10:30"), at(2, "12:00")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.conflictCount").value(1))
                .andExpect(jsonPath("$.conflicts", hasSize(1)))
                .andExpect(jsonPath("$.conflicts[0].startsAt").value(day(2) + "T10:00:00Z"))
                .andExpect(jsonPath("$.conflicts[0].endsAt").value(day(2) + "T11:00:00Z"))
                .andExpect(jsonPath("$.detail").value(containsString("1 existing reservation")))
                .andExpect(jsonPath("$.detail").value(containsString("10:00–11:00")))
                .andExpect(jsonPath("$.detail").value(containsString("never cancelled by maintenance")))
                // nothing identifies the booker or the reservation
                .andExpect(content().string(not(containsString("bob"))))
                .andExpect(content().string(not(containsString(bob.toString()))))
                .andExpect(content().string(not(containsString(reservation.toString()))))
                .andExpect(content().string(not(containsString("Bob"))));
        assertThat(activePeriods()).as("nothing was scheduled").isZero();
        assertThat(confirmedCount(lab)).as("the reservation is untouched").isEqualTo(1);
    }

    @Test
    void aManagerOfTheResourceIsRefusedWithTheSameExplanation() throws Exception {
        book("10:00", "11:00");

        schedule(manager, at(2, "10:00"), at(2, "11:00")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.conflictCount").value(1))
                .andExpect(content().string(not(containsString("bob.booker@example.com"))));
    }

    @Test
    void severalReservationsAreCountedAndListedEarliestFirstUpToFive() throws Exception {
        for (int hour = 8; hour < 15; hour++) {                       // seven one-hour reservations 08:00-15:00 (direct inserts: the
            insertConfirmed(orgId, lab, bob,                          // per-user booking limit is about booking, not maintenance)
                    java.time.Instant.parse(day(2) + String.format("T%02d:00:00Z", hour)),
                    java.time.Instant.parse(day(2) + String.format("T%02d:00:00Z", hour + 1)));
        }

        schedule(admin, at(2, "07:00"), at(2, "16:00")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.conflictCount").value(7))
                .andExpect(jsonPath("$.conflicts", hasSize(5)))
                .andExpect(jsonPath("$.conflicts[0].startsAt").value(day(2) + "T08:00:00Z"))
                .andExpect(jsonPath("$.conflicts[4].startsAt").value(day(2) + "T12:00:00Z"))
                .andExpect(jsonPath("$.detail").value(containsString("7 existing reservations")))
                .andExpect(jsonPath("$.detail").value(containsString("and 2 more")));
    }

    @Test
    void aWaitlistOfferOnHoldCountsBecauseItOccupiesTheResource() throws Exception {
        jdbc.update("""
                insert into reservations (organization_id, resource_id, user_id, starts_at, ends_at, status, offer_expires_at,
                                          idempotency_key, request_fingerprint)
                values (?, ?, ?, ?::timestamptz, ?::timestamptz, 'OFFERED', now() + interval '10 minutes', 'hold', 'fp')
                """, orgId, lab, bob, day(2) + "T10:00:00Z", day(2) + "T11:00:00Z");

        schedule(admin, at(2, "10:30"), at(2, "10:45")).andExpect(status().isConflict()).andExpect(jsonPath("$.conflictCount").value(1));
    }

    @Test
    void timesInTheMessageAreInTheResourcesOwnTimeZoneAndAMidnightCrossingShowsBothDates() throws Exception {
        UUID berlin = createResource(orgId, "Berlin lab", "Europe/Berlin");
        openAllWeek(berlin, "00:00", "23:59");
        // 23:00 to 01:00 the next day, Berlin local time (inserted directly: weekly schedules have no overnight intervals)
        java.time.ZoneId zone = java.time.ZoneId.of("Europe/Berlin");
        insertConfirmed(orgId, berlin, bob, java.time.LocalDateTime.of(day(2), java.time.LocalTime.of(23, 0)).atZone(zone).toInstant(),
                java.time.LocalDateTime.of(day(3), java.time.LocalTime.of(1, 0)).atZone(zone).toInstant());
        String url = "/api/v1/resources/" + berlin + "/maintenance";

        postAs(admin, url, json("start", at(2, "22:00"), "end", at(3, "02:00"), "reason", "Night works")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(containsString(day(2) + " 23:00–" + day(3) + " 01:00")))
                .andExpect(jsonPath("$.detail").value(containsString("Europe/Berlin")))
                .andExpect(jsonPath("$.conflicts[0].startsAt").exists());
    }

    // ---- update ----------------------------------------------------------------------------------------

    @Test
    void movingMaintenanceOntoAReservationIsRefused() throws Exception {
        book("10:00", "11:00");
        String id = com.jayway.jsonpath.JsonPath.read(schedule(admin, at(2, "14:00"), at(2, "15:00")).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(), "$.id");

        patchAs(admin, maintenanceUrl + "/" + id, json("start", at(2, "10:30"), "end", at(2, "11:30"))).andExpect(status().isConflict())
                .andExpect(jsonPath("$.conflictCount").value(1));
        patchAs(manager, maintenanceUrl + "/" + id, json("end", at(2, "16:00"))).andExpect(status().isOk());   // still clear of it
        getAs(admin, maintenanceUrl).andExpect(status().isOk());
    }

    @Test
    void anExistingPeriodThatAlreadyOverlapsCanStillChangeItsReasonOrShrinkButNeverGrowOverNewReservations() throws Exception {
        book("10:00", "11:00");
        book("13:00", "14:00");
        // legacy data: this period was created before the rule existed (inserted directly)
        UUID legacy = addMaintenance(lab, day(2) + "T09:00:00Z", day(2) + "T12:00:00Z", "Old works");
        String url = maintenanceUrl + "/" + legacy;

        patchAs(admin, url, json("reason", "Repainting")).andExpect(status().isOk());                          // reason only: never fails
        patchAs(admin, url, json("start", at(2, "09:30"), "end", at(2, "11:30"))).andExpect(status().isOk()); // shrinks, same reservation as before
        patchAs(admin, url, json("end", at(2, "14:30"))).andExpect(status().isConflict())                      // would newly cover 13:00-14:00
                .andExpect(jsonPath("$.conflictCount").value(1))
                .andExpect(jsonPath("$.conflicts[0].startsAt").value(day(2) + "T13:00:00Z"));
    }

    // ---- who may ask, and what they learn --------------------------------------------------------------

    @Test
    void peopleWithoutRightsGetNoReservationDetailsNotEvenFromAConflictResponse() throws Exception {
        book("10:00", "11:00");

        for (MockHttpSession caller : new MockHttpSession[] { member, otherManager, outsider }) {
            schedule(caller, at(2, "10:00"), at(2, "11:00")).andExpect(status().isForbidden())
                    .andExpect(content().string(not(containsString("conflict"))))
                    .andExpect(content().string(not(containsString("10:00"))))
                    .andExpect(content().string(not(containsString("existing reservation"))));
        }
        schedule(null, at(2, "10:00"), at(2, "11:00")).andExpect(status().isUnauthorized());
        assertThat(activePeriods()).isZero();
    }

    @Test
    void theRuleAppliesInThePageToo() throws Exception {
        book("10:00", "11:00");

        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/resources/" + lab + "/maintenance")
                        .session(admin).with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf())
                        .param("start", at(2, "10:30")).param("end", at(2, "11:30")).param("reason", "Floor works"))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.view().name("resource-maintenance"))
                .andExpect(content().string(containsString("1 reservation is in the way")))
                .andExpect(content().string(containsString(day(2) + " 10:00–11:00")))
                .andExpect(content().string(containsString(day(2) + "T10:30")))     // the typed values are kept in the form
                .andExpect(content().string(not(containsString("bob.booker@example.com"))));
        assertThat(activePeriods()).isZero();
    }
}
