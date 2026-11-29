package com.slotwise.reservation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.zone.ZoneOffsetTransition;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;

import com.slotwise.organization.MembershipStatus;
import com.slotwise.organization.Role;

class ReservationBookingIT extends ReservationIntegrationTest {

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

    @Test
    void aMemberBooksAnOpenSlotAndOwnsTheReservation() throws Exception {
        book(bobS, lab, at(2, "10:00"), at(2, "11:00"), "key-booking-1").andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").exists())
                .andExpect(jsonPath("$.resourceId").value(lab.toString()))
                .andExpect(jsonPath("$.organizationId").value(orgA.toString()))
                .andExpect(jsonPath("$.userId").value(bob.toString()))
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.startsAtLocal").value(at(2, "10:00:00")))
                .andExpect(jsonPath("$.timeZone").value("UTC"))
                .andExpect(jsonPath("$.canCancel").value(true))
                .andExpect(jsonPath("$.userEmail").doesNotExist());

        assertThat(confirmedCount(lab)).isEqualTo(1);
        // The instant is stored exactly, whatever the JVM and session time zone are.
        assertThat(jdbc.queryForObject("select to_char(starts_at at time zone 'UTC', 'YYYY-MM-DD\"T\"HH24:MI') from reservations", String.class))
                .isEqualTo(at(2, "10:00"));
    }

    @Test
    void theBookerCannotBeChosenByTheClient() throws Exception {
        mvc.perform(post("/api/v1/reservations").session(bobS).with(csrf()).header("Idempotency-Key", "key-forged-01")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"resourceId\":\"" + lab + "\",\"start\":\"" + at(2, "10:00") + "\",\"end\":\"" + at(2, "11:00")
                        + "\",\"userId\":\"" + carol + "\",\"organizationId\":\"" + UUID.randomUUID() + "\",\"status\":\"CANCELLED\"}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.userId").value(bob.toString()))
                .andExpect(jsonPath("$.status").value("CONFIRMED")).andExpect(jsonPath("$.organizationId").value(orgA.toString()));
    }

    @Test
    void overlappingReservationsAreRejectedForEveryKindOfOverlap() throws Exception {
        book(bobS, lab, at(2, "10:00"), at(2, "12:00"), "key-first-001").andExpect(status().isCreated());

        book(carolS, lab, at(2, "10:00"), at(2, "12:00"), "key-ovl-0001").andExpect(status().isConflict());   // identical
        book(carolS, lab, at(2, "11:00"), at(2, "13:00"), "key-ovl-0002").andExpect(status().isConflict());   // later overlap
        book(carolS, lab, at(2, "09:00"), at(2, "10:30"), "key-ovl-0003").andExpect(status().isConflict());   // earlier overlap
        book(carolS, lab, at(2, "10:30"), at(2, "11:00"), "key-ovl-0004").andExpect(status().isConflict());   // contained
        book(carolS, lab, at(2, "09:00"), at(2, "13:00"), "key-ovl-0005").andExpect(status().isConflict())    // containing
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.not(containsString("exclusion"))));

        assertThat(confirmedCount(lab)).isEqualTo(1);
        assertThat(overlappingPairs()).isZero();
    }

    @Test
    void adjacentReservationsAreAllowedBecauseIntervalsAreHalfOpen() throws Exception {
        book(bobS, lab, at(2, "10:00"), at(2, "11:00"), "key-adj-00001").andExpect(status().isCreated());
        book(carolS, lab, at(2, "11:00"), at(2, "12:00"), "key-adj-00002").andExpect(status().isCreated());
        book(carolS, lab, at(2, "09:00"), at(2, "10:00"), "key-adj-00003").andExpect(status().isCreated());

        assertThat(confirmedCount(lab)).isEqualTo(3);
        assertThat(overlappingPairs()).isZero();
    }

    @Test
    void differentResourcesCanBeBookedForTheSameTime() throws Exception {
        UUID other = createResource(orgA, "Other lab");
        openAllWeek(other, "00:00", "23:59");

        book(bobS, lab, at(2, "10:00"), at(2, "11:00"), "key-res-00001").andExpect(status().isCreated());
        book(carolS, other, at(2, "10:00"), at(2, "11:00"), "key-res-00002").andExpect(status().isCreated());
    }

    @Test
    void aCancelledReservationNoLongerBlocksTheSlot() throws Exception {
        UUID first = bookOk(bobS, lab, at(2, "10:00"), at(2, "11:00"));
        book(carolS, lab, at(2, "10:00"), at(2, "11:00"), "key-reb-00001").andExpect(status().isConflict());

        postAs(bobS, "/api/v1/reservations/" + first + "/cancel", "{}").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        book(carolS, lab, at(2, "10:00"), at(2, "11:00"), "key-reb-00002").andExpect(status().isCreated());
        assertThat(confirmedCount(lab)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from reservations", Integer.class)).isEqualTo(2); // history kept
    }

    @Test
    void bookingOutsideOperatingHoursIsRejected() throws Exception {
        UUID office = createResource(orgA, "Office hours only");
        openAllWeek(office, "09:00", "17:00");

        book(bobS, office, at(2, "08:00"), at(2, "09:30"), "key-hrs-00001").andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.detail").value(containsString("operating hours")));  // starts before opening
        book(bobS, office, at(2, "16:30"), at(2, "17:30"), "key-hrs-00002").andExpect(status().isUnprocessableEntity()); // ends after closing
        book(bobS, office, at(2, "19:00"), at(2, "20:00"), "key-hrs-00003").andExpect(status().isUnprocessableEntity());
        book(bobS, office, at(2, "09:00"), at(2, "17:00"), "key-hrs-00004").andExpect(status().isUnprocessableEntity()); // 8h > default max 4h
        book(bobS, office, at(2, "09:00"), at(2, "10:00"), "key-hrs-00005").andExpect(status().isCreated());              // exactly at opening
        book(bobS, office, at(2, "16:00"), at(2, "17:00"), "key-hrs-00006").andExpect(status().isCreated());              // exactly until closing
    }

    @Test
    void aClosedDayCannotBeBooked() throws Exception {
        UUID closed = createResource(orgA, "Never open");

        book(bobS, closed, at(2, "10:00"), at(2, "11:00"), "key-cls-00001").andExpect(status().isUnprocessableEntity());
    }

    @Test
    void bookingOverMaintenanceIsRejectedButAdjacentIsFine() throws Exception {
        addMaintenance(lab, day(2) + "T12:00:00Z", day(2) + "T14:00:00Z", "Repairs");

        book(bobS, lab, at(2, "11:30"), at(2, "12:30"), "key-mnt-00001").andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.detail").value(containsString("maintenance")));
        book(bobS, lab, at(2, "13:00"), at(2, "14:30"), "key-mnt-00002").andExpect(status().isUnprocessableEntity());
        book(bobS, lab, at(2, "12:30"), at(2, "13:00"), "key-mnt-00003").andExpect(status().isUnprocessableEntity());
        book(bobS, lab, at(2, "11:00"), at(2, "12:00"), "key-mnt-00004").andExpect(status().isCreated());
        book(bobS, lab, at(2, "14:00"), at(2, "15:00"), "key-mnt-00005").andExpect(status().isCreated());
    }

    @Test
    void inactiveAndUnderMaintenanceResourcesCannotBeBooked() throws Exception {
        setStatus(lab, com.slotwise.resource.ResourceStatus.UNDER_MAINTENANCE);
        book(bobS, lab, at(2, "10:00"), at(2, "11:00"), "key-sta-00001").andExpect(status().isUnprocessableEntity());

        setStatus(lab, com.slotwise.resource.ResourceStatus.INACTIVE);
        book(bobS, lab, at(2, "10:00"), at(2, "11:00"), "key-sta-00002").andExpect(status().isNotFound());
        book(aliceS, lab, at(2, "10:00"), at(2, "11:00"), "key-sta-00003").andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.detail").value(containsString("inactive")));

        assertThat(confirmedCount(lab)).isZero();
    }

    // ---- policies ---------------------------------------------------------------------------------------

    @Test
    void theDefaultPolicyIsEnforced() throws Exception {
        book(bobS, lab, at(2, "10:00"), at(2, "10:15"), "key-pol-00001").andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.detail").value(containsString("at least 30")));                          // too short
        book(bobS, lab, at(2, "10:00"), at(2, "15:00"), "key-pol-00002").andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.detail").value(containsString("at most 240")));                         // too long
        book(bobS, lab, at(2, "10:00"), at(2, "11:10"), "key-pol-00003").andExpect(status().isUnprocessableEntity()); // not a multiple of 30
        book(bobS, lab, at(2, "10:10"), at(2, "11:10"), "key-pol-00004").andExpect(status().isUnprocessableEntity()); // off the grid
        book(bobS, lab, at(-1, "10:00"), at(-1, "11:00"), "key-pol-00005").andExpect(status().isUnprocessableEntity()); // in the past
        book(bobS, lab, at(31, "10:00"), at(31, "11:00"), "key-pol-00006").andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.detail").value(containsString("30 days in advance")));                  // beyond the window

        assertThat(confirmedCount(lab)).isZero();
    }

    @Test
    void minimumNoticeIsMeasuredFromNow() throws Exception {
        // Require a week's notice: two days ahead is too soon, eight days ahead is fine.
        putPolicy(aliceS, lab, 30, 240, 30, 30, 7 * 24 * 60, 60, 3).andExpect(status().isOk());

        book(bobS, lab, at(2, "10:00"), at(2, "11:00"), "key-not-00001").andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.detail").value(containsString("10080 minutes from now")));
        book(bobS, lab, at(8, "10:00"), at(8, "11:00"), "key-not-00002").andExpect(status().isCreated());
    }

    @Test
    void theActiveReservationLimitCountsOnlyConfirmedReservationsThatHaveNotEnded() throws Exception {
        UUID first = bookOk(bobS, lab, at(2, "08:00"), at(2, "09:00"));
        bookOk(bobS, lab, at(2, "10:00"), at(2, "11:00"));
        bookOk(bobS, lab, at(2, "12:00"), at(2, "13:00"));

        book(bobS, lab, at(2, "14:00"), at(2, "15:00"), "key-lim-00001").andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.detail").value(containsString("maximum of 3")));
        // Other users and other resources are unaffected.
        book(carolS, lab, at(2, "14:00"), at(2, "15:00"), "key-lim-00002").andExpect(status().isCreated());

        postAs(bobS, "/api/v1/reservations/" + first + "/cancel", "{}").andExpect(status().isOk());
        book(bobS, lab, at(2, "14:00"), at(2, "15:00"), "key-lim-00003").andExpect(status().isConflict()); // slot taken, but no longer over the limit
        book(bobS, lab, at(2, "16:00"), at(2, "17:00"), "key-lim-00004").andExpect(status().isCreated());
    }

    @Test
    void administratorsConfigureThePolicyAndItChangesWhatIsAccepted() throws Exception {
        putPolicy(aliceS, lab, 15, 60, 15, 5, 0, 120, 1).andExpect(status().isOk());

        book(bobS, lab, at(2, "10:00"), at(2, "10:15"), "key-cfg-00001").andExpect(status().isCreated());   // 15 minutes now allowed
        book(bobS, lab, at(2, "11:00"), at(2, "11:15"), "key-cfg-00002").andExpect(status().isUnprocessableEntity()); // limit 1
        book(carolS, lab, at(2, "12:00"), at(2, "13:30"), "key-cfg-00003").andExpect(status().isUnprocessableEntity()); // max 60
        book(carolS, lab, at(10, "12:00"), at(10, "12:15"), "key-cfg-00004").andExpect(status().isUnprocessableEntity()); // 5-day window
    }

    // ---- time zones -------------------------------------------------------------------------------------

    @Test
    void localTimesAreInterpretedInTheResourcesZone() throws Exception {
        UUID berlin = createResource(orgA, "Berlin lab", "Europe/Berlin");
        openAllWeek(berlin, "00:00", "23:59");
        LocalDateTime local = LocalDateTime.of(day(5), java.time.LocalTime.of(10, 0));
        Instant expected = local.atZone(ZoneId.of("Europe/Berlin")).toInstant();

        book(bobS, berlin, local.toString(), local.plusHours(1).toString(), "key-tz-000001").andExpect(status().isCreated())
                .andExpect(jsonPath("$.startsAt").value(expected.toString()))
                .andExpect(jsonPath("$.startsAtLocal").value(local + ":00"))
                .andExpect(jsonPath("$.timeZone").value("Europe/Berlin"));
        // The same moment, written with an explicit offset, conflicts with it.
        book(carolS, berlin, expected + "", expected.plusSeconds(3600) + "", "key-tz-000002").andExpect(status().isConflict());
    }

    @Test
    void bookingsAcrossTheSpringForwardChangeUseRealTimeAndTheGapIsRejected() throws Exception {
        UUID berlin = createResource(orgA, "Berlin lab", "Europe/Berlin");
        openAllWeek(berlin, "00:00", "23:59");
        putPolicy(aliceS, berlin, 30, 240, 30, 730, 0, 60, 3).andExpect(status().isOk());
        ZoneOffsetTransition gap = ZoneId.of("Europe/Berlin").getRules().nextTransition(Instant.now().plusSeconds(3 * 86400));
        while (!gap.isGap()) {
            gap = ZoneId.of("Europe/Berlin").getRules().nextTransition(gap.getInstant().plusSeconds(86400));
        }
        LocalDateTime start = gap.getDateTimeBefore().minusHours(1);   // 01:00 local, before the change
        LocalDateTime end = gap.getDateTimeAfter().plusMinutes(30);    // 03:30 local, after the change

        book(bobS, berlin, start.toString(), end.toString(), "key-dst-00001").andExpect(status().isCreated())
                .andExpect(jsonPath("$.startsAt").value(start.atZone(ZoneId.of("Europe/Berlin")).toInstant().toString()))
                .andExpect(jsonPath("$.endsAt").value(end.atZone(ZoneId.of("Europe/Berlin")).toInstant().toString()));
        // 01:00 local to 03:30 local is only 1.5 real hours; a start inside the skipped hour does not exist.
        book(carolS, berlin, gap.getDateTimeBefore().plusMinutes(30).toString(), end.plusHours(1).toString(), "key-dst-00002")
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.detail").value(containsString("does not exist")));
    }

    // ---- request validation -----------------------------------------------------------------------------

    @Test
    void malformedRequestsAreBadRequests() throws Exception {
        book(bobS, lab, "soon", "later", "key-bad-00001").andExpect(status().isBadRequest());
        book(bobS, lab, at(2, "11:00"), at(2, "10:00"), "key-bad-00002").andExpect(status().isUnprocessableEntity());
        book(bobS, lab, at(2, "10:00"), at(2, "10:00"), "key-bad-00003").andExpect(status().isUnprocessableEntity());
        mvc.perform(post("/api/v1/reservations").session(bobS).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(json("resourceId", lab.toString(), "start", at(2, "10:00"), "end", at(2, "11:00"))))
                .andExpect(status().isBadRequest());                                  // no Idempotency-Key header
        book(bobS, lab, at(2, "10:00"), at(2, "11:00"), "short").andExpect(status().isBadRequest()); // key too short
        postAs(bobS, "/api/v1/reservations", "{}").andExpect(status().isBadRequest());
    }

    @Test
    void anonymousAndCsrfLessRequestsAreRejected() throws Exception {
        mvc.perform(post("/api/v1/reservations").with(csrf()).header("Idempotency-Key", "key-anon-0001")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json("resourceId", lab.toString(), "start", at(2, "10:00"), "end", at(2, "11:00"))))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/reservations").session(bobS).header("Idempotency-Key", "key-csrf-0001")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json("resourceId", lab.toString(), "start", at(2, "10:00"), "end", at(2, "11:00"))))
                .andExpect(status().isForbidden());
        assertThat(confirmedCount(lab)).isZero();
    }

    // ---- who may book -----------------------------------------------------------------------------------

    @Test
    void onlyActiveMembersOfAnActiveOrganizationCanBook() throws Exception {
        UUID mallory = registerUser("mallory@example.com");
        MockHttpSession malloryS = login("mallory@example.com");
        book(malloryS, lab, at(2, "10:00"), at(2, "11:00"), "key-who-00001").andExpect(status().isForbidden());   // not a member

        setMembership(orgA, carol, Role.USER, MembershipStatus.INACTIVE);
        book(carolS, lab, at(2, "10:00"), at(2, "11:00"), "key-who-00002").andExpect(status().isForbidden());     // inactive member
        setMembership(orgA, carol, Role.USER, MembershipStatus.ACTIVE);

        jdbc.update("update organizations set status = 'SUSPENDED' where id = ?", orgA);
        book(bobS, lab, at(2, "10:00"), at(2, "11:00"), "key-who-00003").andExpect(status().isForbidden());       // suspended organization
        book(aliceS, lab, at(2, "10:00"), at(2, "11:00"), "key-who-00004").andExpect(status().isForbidden());     // even an administrator
        jdbc.update("update organizations set status = 'ACTIVE' where id = ?", orgA);

        book(bobS, UUID.randomUUID(), at(2, "10:00"), at(2, "11:00"), "key-who-00005").andExpect(status().isForbidden()); // unknown resource
        assertThat(mallory).isNotNull();
        assertThat(confirmedCount(lab)).isZero();
        book(carolS, lab, at(2, "10:00"), at(2, "11:00"), "key-who-00006").andExpect(status().isCreated());       // back to normal
    }

    private org.springframework.test.web.servlet.ResultActions putPolicy(MockHttpSession session, UUID resource, int min,
            int max, int slot, int advance, int notice, int cutoff, int active) throws Exception {
        return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .put("/api/v1/resources/" + resource + "/reservation-policy").session(session).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"minDurationMinutes\":" + min + ",\"maxDurationMinutes\":" + max
                        + ",\"slotMinutes\":" + slot + ",\"maxAdvanceDays\":" + advance + ",\"minNoticeMinutes\":" + notice
                        + ",\"cancellationCutoffMinutes\":" + cutoff + ",\"maxActivePerUser\":" + active + "}"));
    }
}
