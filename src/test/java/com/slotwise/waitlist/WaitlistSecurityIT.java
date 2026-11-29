package com.slotwise.waitlist;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;

import com.slotwise.organization.MembershipStatus;
import com.slotwise.organization.Role;

/** Who may see and do what with waitlist entries, offers and queues. Unknown and foreign ids are both 403. */
class WaitlistSecurityIT extends WaitlistIntegrationTest {

    private final String START = at(5, "10:00");
    private final String END = at(5, "11:00");
    private UUID bobEntry;
    private UUID carolEntry;
    private UUID holdOfBob;

    /** Bob holds an offer, Carol is still waiting. */
    @BeforeEach
    void offerToBob() throws Exception {
        UUID[] ids = occupiedByAliceWithBobAndCarolWaiting(START, END);
        bobEntry = ids[1];
        carolEntry = ids[2];
        cancelReservation(alice, ids[0]).andExpect(status().isOk());
        holdOfBob = holdOf(bobEntry);
    }

    @Test
    void anotherMemberCannotSeeAcceptDeclineOrCancelSomeoneElsesEntry() throws Exception {
        getAs(carol, "/api/v1/waitlist/" + bobEntry).andExpect(status().isForbidden());
        accept(carol, bobEntry).andExpect(status().isForbidden());
        decline(carol, bobEntry).andExpect(status().isForbidden());
        cancelEntry(carol, bobEntry).andExpect(status().isForbidden());

        assertThat(entryStatus(bobEntry)).isEqualTo("OFFERED");
        assertThat(reservationStatus(holdOfBob)).isEqualTo("OFFERED");
    }

    @Test
    void anAdministratorCannotActOnAnotherUsersOffer() throws Exception {
        getAs(admin, "/api/v1/waitlist/" + bobEntry).andExpect(status().isForbidden());
        accept(admin, bobEntry).andExpect(status().isForbidden());
        decline(admin, bobEntry).andExpect(status().isForbidden());
        cancelEntry(admin, bobEntry).andExpect(status().isForbidden());
        assertThat(entryStatus(bobEntry)).isEqualTo("OFFERED");
    }

    @Test
    void unknownIdsLookJustLikeForeignOnes() throws Exception {
        UUID unknown = UUID.randomUUID();
        getAs(bob, "/api/v1/waitlist/" + unknown).andExpect(status().isForbidden());
        accept(bob, unknown).andExpect(status().isForbidden());
        decline(bob, unknown).andExpect(status().isForbidden());
        cancelEntry(bob, unknown).andExpect(status().isForbidden());
    }

    @Test
    void aUserFromAnotherOrganizationGetsNothing() throws Exception {
        UUID outsider = registerUser("outsider@wl.test");
        createOrganization(outsider, "other-org");
        MockHttpSession stranger = login("outsider@wl.test");

        getAs(stranger, "/api/v1/waitlist/" + bobEntry).andExpect(status().isForbidden());
        accept(stranger, bobEntry).andExpect(status().isForbidden());
        getAs(stranger, "/api/v1/resources/" + resourceId + "/waitlist").andExpect(status().isForbidden());
        join(stranger, resourceId, START, END).andExpect(status().isForbidden());
        getAs(stranger, "/api/v1/waitlist/me").andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(0));
    }

    @Test
    void everyEndpointNeedsAuthentication() throws Exception {
        getAs(null, "/api/v1/waitlist/me").andExpect(status().isUnauthorized());
        getAs(null, "/api/v1/waitlist/" + bobEntry).andExpect(status().isUnauthorized());
        accept(null, bobEntry).andExpect(status().isUnauthorized());
        decline(null, bobEntry).andExpect(status().isUnauthorized());
        cancelEntry(null, bobEntry).andExpect(status().isUnauthorized());
        getAs(null, "/api/v1/resources/" + resourceId + "/waitlist").andExpect(status().isUnauthorized());
        getAs(null, "/api/v1/notifications/me").andExpect(status().isUnauthorized());
    }

    @Test
    void stateChangingRequestsWithoutACsrfTokenAreRejected() throws Exception {
        mvc.perform(post("/api/v1/waitlist/" + bobEntry + "/accept").session(bob)).andExpect(status().isForbidden());
        mvc.perform(post("/waitlist/" + bobEntry + "/accept").session(bob)).andExpect(status().isForbidden());
        mvc.perform(post("/waitlist/" + bobEntry + "/decline").session(bob)).andExpect(status().isForbidden());
        assertThat(entryStatus(bobEntry)).isEqualTo("OFFERED");
    }

    @Test
    void aDeactivatedMemberLosesAccessToTheirOwnEntries() throws Exception {
        setMembership(orgId, bobId, Role.USER, MembershipStatus.INACTIVE);

        getAs(bob, "/api/v1/waitlist/" + bobEntry).andExpect(status().isForbidden());
        accept(bob, bobEntry).andExpect(status().isForbidden());
        getAs(bob, "/api/v1/waitlist/me").andExpect(jsonPath("$.totalElements").value(0));
    }

    @Test
    void myListShowsOnlyMyOwnEntries() throws Exception {
        getAs(bob, "/api/v1/waitlist/me").andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(bobEntry.toString()))
                .andExpect(jsonPath("$.content[0].status").value("OFFERED"));
        getAs(carol, "/api/v1/waitlist/me?view=ACTIVE").andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(carolEntry.toString()));
        getAs(alice, "/api/v1/waitlist/me").andExpect(jsonPath("$.totalElements").value(0));
        getAs(carol, "/api/v1/waitlist/me?view=HISTORY").andExpect(jsonPath("$.totalElements").value(0));
    }

    // ---- the manager queue -------------------------------------------------------------------------------

    @Test
    void theQueueIsVisibleToAdministratorsAndAssignedManagersOnly() throws Exception {
        UUID managerId = registerUser("manager@wl.test");
        addMember(orgId, managerId, Role.RESOURCE_MANAGER);
        MockHttpSession manager = login("manager@wl.test");
        String url = "/api/v1/resources/" + resourceId + "/waitlist";

        getAs(alice, url).andExpect(status().isForbidden()); // ordinary member
        getAs(manager, url).andExpect(status().isForbidden()); // manager, but not assigned to this resource
        assign(orgId, resourceId, managerId);
        getAs(manager, url).andExpect(status().isOk());
        getAs(admin, url).andExpect(status().isOk());

        UUID otherResource = createResource(orgId, "Other");
        getAs(manager, "/api/v1/resources/" + otherResource + "/waitlist").andExpect(status().isForbidden());
        getAs(admin, "/api/v1/resources/" + UUID.randomUUID() + "/waitlist").andExpect(status().isForbidden());
    }

    @Test
    void theQueueShowsOrderAndStateButNoPersonalData() throws Exception {
        String body = getAs(admin, "/api/v1/resources/" + resourceId + "/waitlist").andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.content[0].order").value(1))
                .andExpect(jsonPath("$.content[0].status").value("OFFERED"))
                .andExpect(jsonPath("$.content[0].offerExpiresAt").isNotEmpty())
                .andExpect(jsonPath("$.content[1].order").value(2))
                .andExpect(jsonPath("$.content[1].status").value("WAITING"))
                .andExpect(jsonPath("$.content[0].startsAt").isNotEmpty())
                .andExpect(jsonPath("$.content[0].userId").doesNotExist())
                .andExpect(jsonPath("$.content[0].userName").doesNotExist())
                .andReturn().getResponse().getContentAsString();

        for (String secret : new String[] { "bob", "carol", "Bob", "wl.test", bobId.toString(), carolId.toString() }) {
            assertThat(body).as("queue must not leak " + secret).doesNotContain(secret);
        }
    }

    @Test
    void managerPagesNeverNameThePeopleWaiting() throws Exception {
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .get("/resources/" + resourceId + "/waitlist").session(admin)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Waitlist")))
                .andExpect(content().string(not(containsString("bob@wl.test"))))
                .andExpect(content().string(not(containsString("User bob"))))
                .andExpect(content().string(not(containsString("User carol"))));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .get("/resources/" + resourceId + "/waitlist").session(alice)).andExpect(status().isForbidden());
    }
}
