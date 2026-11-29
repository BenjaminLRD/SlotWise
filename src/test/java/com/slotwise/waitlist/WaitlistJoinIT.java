package com.slotwise.waitlist;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.slotwise.organization.MembershipStatus;
import com.slotwise.organization.Role;
import com.slotwise.resource.ResourceStatus;

/** Joining a waitlist: what is accepted, what is refused and why, against real PostgreSQL. */
class WaitlistJoinIT extends WaitlistIntegrationTest {

    private final String START = at(5, "10:00");
    private final String END = at(5, "11:00");

    @Test
    void joiningAnOccupiedTimeCreatesAWaitingEntryWithAPosition() throws Exception {
        bookOk(alice, resourceId, START, END);

        join(bob, resourceId, START, END).andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("WAITING"))
                .andExpect(jsonPath("$.queuePosition").value(1))
                .andExpect(jsonPath("$.resourceName").value("Lab"))
                .andExpect(jsonPath("$.startsAt").isNotEmpty())
                .andExpect(jsonPath("$.reservationId").doesNotExist())
                .andExpect(jsonPath("$.canCancel").value(true))
                .andExpect(jsonPath("$.canAccept").value(false));

        join(carol, resourceId, START, END).andExpect(status().isCreated()).andExpect(jsonPath("$.queuePosition").value(2));
        assertThat(count("select count(*) from waitlist_entries")).isEqualTo(2);
    }

    @Test
    void theEntryBelongsToTheAuthenticatedUserNotToAnythingInTheRequest() throws Exception {
        bookOk(alice, resourceId, START, END);

        postAs(bob, "/api/v1/resources/" + resourceId + "/waitlist",
                json("start", START, "end", END, "userId", aliceId.toString(), "organizationId", UUID.randomUUID().toString(),
                        "status", "OFFERED")).andExpect(status().isCreated());

        assertThat(jdbc.queryForObject("select user_id from waitlist_entries", UUID.class)).isEqualTo(bobId);
        assertThat(entryStatusOfOnly()).isEqualTo("WAITING");
    }

    @Test
    void joiningAFreeTimeIsRefusedWithGuidanceToBookInstead() throws Exception {
        join(bob, resourceId, START, END).andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(containsString("Book it instead")));
        assertThat(count("select count(*) from waitlist_entries")).isZero();
    }

    @Test
    void aPartialOverlapCountsAsOccupied() throws Exception {
        bookOk(alice, resourceId, at(5, "10:30"), at(5, "11:30"));
        join(bob, resourceId, START, END).andExpect(status().isCreated());
        // Adjacent (half-open) is free, so there is nothing to wait for.
        join(carol, resourceId, at(5, "11:30"), at(5, "12:30")).andExpect(status().isConflict());
    }

    @Test
    void anActiveOfferAlsoCountsAsOccupied() throws Exception {
        UUID[] ids = occupiedByAliceWithBobAndCarolWaiting(START, END);
        cancelReservation(alice, ids[0]).andExpect(status().isOk()); // Bob now holds an offer
        join(admin, resourceId, START, END).andExpect(status().isCreated()).andExpect(jsonPath("$.queuePosition").value(2));
    }

    @Test
    void aDuplicateActiveEntryIsReplayedNotCreatedTwice() throws Exception {
        bookOk(alice, resourceId, START, END);
        UUID first = joinOk(bob, START, END);

        join(bob, resourceId, START, END).andExpect(status().isOk())
                .andExpect(header().string("Idempotency-Replayed", "true"))
                .andExpect(jsonPath("$.id").value(first.toString()));

        assertThat(count("select count(*) from waitlist_entries where user_id = ?", bobId)).isEqualTo(1);
    }

    @Test
    void afterLeavingTheSameTimeCanBeJoinedAgainAsANewEntry() throws Exception {
        bookOk(alice, resourceId, START, END);
        UUID first = joinOk(bob, START, END);
        cancelEntry(bob, first).andExpect(status().isOk());

        UUID second = joinOk(bob, START, END);

        assertThat(second).isNotEqualTo(first);
        assertThat(entryStatus(first)).isEqualTo("CANCELLED");
        assertThat(entryStatus(second)).isEqualTo("WAITING");
    }

    @Test
    void theSameRulesAsABookingApply() throws Exception {
        bookOk(alice, resourceId, START, END);
        // too short, too long, off the 30 minute grid, in the past, too far ahead
        join(bob, resourceId, at(5, "10:00"), at(5, "10:15")).andExpect(status().isUnprocessableEntity());
        join(bob, resourceId, at(5, "06:00"), at(5, "12:30")).andExpect(status().isUnprocessableEntity());
        join(bob, resourceId, at(5, "10:10"), at(5, "11:10")).andExpect(status().isUnprocessableEntity());
        join(bob, resourceId, at(-1, "10:00"), at(-1, "11:00")).andExpect(status().isUnprocessableEntity());
        join(bob, resourceId, at(90, "10:00"), at(90, "11:00")).andExpect(status().isUnprocessableEntity());
        join(bob, resourceId, END, START).andExpect(status().isUnprocessableEntity());
        join(bob, resourceId, "not a date", END).andExpect(status().isBadRequest());
        assertThat(count("select count(*) from waitlist_entries")).isZero();
    }

    @Test
    void theOutsideOfOperatingHoursAndMaintenanceAreRefused() throws Exception {
        UUID limited = createResource(orgId, "Studio");
        openAllWeek(limited, "09:00", "17:00");
        bookOk(alice, limited, at(5, "10:00"), at(5, "11:00"));
        join(bob, limited, at(5, "18:00"), at(5, "19:00")).andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.detail").value(containsString("operating hours")));

        LocalDate day = day(5);
        addMaintenance(limited, day + "T13:00:00Z", day + "T15:00:00Z", "Repairs");
        // Occupied *and* in maintenance: it can never be offered, so it cannot be waited for.
        UUID other = createResource(orgId, "Hall");
        openAllWeek(other, "00:00", "23:59");
        bookOk(alice, other, at(5, "14:00"), at(5, "15:00"));
        addMaintenance(other, day + "T14:00:00Z", day + "T16:00:00Z", "Floor");
        join(bob, other, at(5, "14:00"), at(5, "15:00")).andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.detail").value(containsString("maintenance")));
    }

    @Test
    void localTimesAreReadInTheResourcesZoneAndIntervalsCompareAsExactInstants() throws Exception {
        UUID tokyo = createResource(orgId, "Tokyo room", "Asia/Tokyo");
        openAllWeek(tokyo, "00:00", "23:59");
        bookOk(alice, tokyo, at(5, "10:00"), at(5, "11:00")); // 10:00 Tokyo = 01:00Z

        UUID entry = UUID.fromString(com.jayway.jsonpath.JsonPath.read(
                join(bob, tokyo, at(5, "10:00"), at(5, "11:00")).andExpect(status().isCreated())
                        .andExpect(jsonPath("$.timeZone").value("Asia/Tokyo"))
                        .andExpect(jsonPath("$.startsAtLocal").value(day(5) + "T10:00:00")).andReturn().getResponse()
                        .getContentAsString(), "$.id"));
        // The same instants written with an offset are the same request.
        join(bob, tokyo, day(5) + "T01:00:00Z", day(5) + "T02:00:00Z").andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(entry.toString()));
        assertThat(count("select count(*) from waitlist_entries where starts_at = ?::timestamptz",
                day(5) + "T01:00:00Z")).isEqualTo(1);
    }

    @Test
    void aTimeThatDoesNotExistBecauseOfDaylightSavingIsRefused() throws Exception {
        UUID newYork = createResource(orgId, "NY room", "America/New_York");
        openAllWeek(newYork, "00:00", "23:59");
        join(bob, newYork, "2027-03-14T02:30", "2027-03-14T03:30").andExpect(status().isUnprocessableEntity());
    }

    @Test
    void aUserCannotHoldMoreThanTheConfiguredNumberOfActiveEntriesPerResource() throws Exception {
        org.springframework.mock.web.MockHttpSession[] holders = { alice, admin, carol }; // each may hold only 3 bookings
        for (int i = 0; i < 5; i++) {
            String start = at(5 + i, "10:00");
            bookOk(holders[i % 3], resourceId, start, at(5 + i, "11:00"));
            joinOk(bob, start, at(5 + i, "11:00"));
        }
        bookOk(holders[5 % 3], resourceId, at(11, "10:00"), at(11, "11:00"));
        join(bob, resourceId, at(11, "10:00"), at(11, "11:00")).andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.detail").value(containsString("maximum of 5")));
    }

    @Test
    void joiningRequiresAMemberOfTheResourcesOrganization() throws Exception {
        bookOk(alice, resourceId, START, END);
        UUID outsider = registerUser("outsider@wl.test");
        UUID otherOrg = createOrganization(outsider, "other-org");
        join(login("outsider@wl.test"), resourceId, START, END).andExpect(status().isForbidden());
        join(null, resourceId, START, END).andExpect(status().isUnauthorized());
        join(bob, UUID.randomUUID(), START, END).andExpect(status().isForbidden()); // unknown id looks like a foreign one

        setMembership(orgId, bobId, Role.USER, MembershipStatus.INACTIVE);
        join(bob, resourceId, START, END).andExpect(status().isForbidden());
        assertThat(otherOrg).isNotNull();
        assertThat(count("select count(*) from waitlist_entries")).isZero();
    }

    @Test
    void inactiveAndMaintenanceResourcesCannotBeWaitedFor() throws Exception {
        bookOk(alice, resourceId, START, END);
        setStatus(resourceId, ResourceStatus.UNDER_MAINTENANCE);
        join(bob, resourceId, START, END).andExpect(status().isUnprocessableEntity());

        setStatus(resourceId, ResourceStatus.INACTIVE);
        join(bob, resourceId, START, END).andExpect(status().isNotFound()); // hidden from ordinary members
        join(admin, resourceId, START, END).andExpect(status().isUnprocessableEntity());
        assertThat(count("select count(*) from waitlist_entries")).isZero();
    }

    @Test
    void theResponseNeverContainsAnotherUsersDetails() throws Exception {
        bookOk(alice, resourceId, START, END);
        join(bob, resourceId, START, END).andExpect(status().isCreated())
                .andExpect(content().string(not(containsString("alice"))))
                .andExpect(content().string(not(containsString("userId"))))
                .andExpect(content().string(not(containsString("email"))));
    }

    private String entryStatusOfOnly() {
        return jdbc.queryForObject("select status from waitlist_entries", String.class);
    }
}
