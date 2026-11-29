package com.slotwise.reservation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;

import com.slotwise.organization.MembershipStatus;
import com.slotwise.organization.Role;

/**
 * Tenant isolation and authorization of reservations.
 *
 * <pre>
 * Organization A: alice = ADMIN, bob = USER, carol = USER, dan = RESOURCE_MANAGER (assigned to a1),
 *                 erin = RESOURCE_MANAGER (assigned to nothing).   Resources a1, a2.
 * Organization B: zed = ADMIN, yan = USER.   Resource b1.
 * </pre>
 */
class ReservationSecurityIT extends ReservationIntegrationTest {

    private UUID alice, bob, carol, dan, erin, zed, yan;
    private UUID orgA, orgB, a1, a2, b1;
    private MockHttpSession aliceS, bobS, carolS, danS, erinS, zedS, yanS;

    @BeforeEach
    void fixtures() throws Exception {
        alice = registerUser("alice@example.com");
        bob = registerUser("bob@example.com");
        carol = registerUser("carol@example.com");
        dan = registerUser("dan@example.com");
        erin = registerUser("erin@example.com");
        zed = registerUser("zed@example.com");
        yan = registerUser("yan@example.com");
        orgA = createOrganization(alice, "org-a");
        orgB = createOrganization(zed, "org-b");
        addMember(orgA, bob, Role.USER);
        addMember(orgA, carol, Role.USER);
        addMember(orgA, dan, Role.RESOURCE_MANAGER);
        addMember(orgA, erin, Role.RESOURCE_MANAGER);
        addMember(orgB, yan, Role.USER);
        a1 = createResource(orgA, "A1");
        a2 = createResource(orgA, "A2");
        b1 = createResource(orgB, "B1");
        for (UUID resource : new UUID[] { a1, a2, b1 }) {
            openAllWeek(resource, "00:00", "23:59");
        }
        assign(orgA, a1, dan);
        aliceS = login("alice@example.com");
        bobS = login("bob@example.com");
        carolS = login("carol@example.com");
        danS = login("dan@example.com");
        erinS = login("erin@example.com");
        zedS = login("zed@example.com");
        yanS = login("yan@example.com");
    }

    // ---- 1. nobody books for someone else ------------------------------------------------------------------

    @Test
    void aUserCannotBookForAnotherUser() throws Exception {
        mvcBookWithExtras(bobS, a1, "\"userId\":\"" + carol + "\",\"user\":\"" + carol + "\"");

        assertThat(jdbc.queryForObject("select user_id from reservations", UUID.class)).isEqualTo(bob);
        assertThat(jdbc.queryForObject("select count(*) from reservations where user_id = ?", Integer.class, carol)).isZero();
    }

    private void mvcBookWithExtras(MockHttpSession session, UUID resource, String extra) throws Exception {
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/reservations")
                .session(session).with(csrf()).header("Idempotency-Key", "extras-key-001").contentType(MediaType.APPLICATION_JSON)
                .content("{\"resourceId\":\"" + resource + "\",\"start\":\"" + at(2, "10:00") + "\",\"end\":\"" + at(2, "11:00") + "\"," + extra + "}"))
                .andExpect(status().isCreated());
    }

    // ---- 2. privacy of reservations -----------------------------------------------------------------------

    @Test
    void aUserCannotReadAnotherUsersPrivateReservation() throws Exception {
        UUID bobs = bookOk(bobS, a1, at(2, "10:00"), at(2, "11:00"));

        getAs(bobS, "/api/v1/reservations/" + bobs).andExpect(status().isOk()).andExpect(jsonPath("$.userId").value(bob.toString()));
        getAs(carolS, "/api/v1/reservations/" + bobs).andExpect(status().isForbidden());
        getAs(carolS, "/api/v1/reservations/me").andExpect(jsonPath("$.content", hasSize(0)));
        getAs(carolS, "/api/v1/resources/" + a1 + "/reservations").andExpect(status().isForbidden());
        getAs(bobS, "/api/v1/resources/" + a1 + "/reservations").andExpect(status().isForbidden());   // even for their own booking
    }

    @Test
    void whatOthersSeeOfAReservationNeverIncludesContactDetails() throws Exception {
        bookOk(bobS, a1, at(2, "10:00"), at(2, "11:00"));

        String body = getAs(aliceS, "/api/v1/resources/" + a1 + "/reservations").andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].userName").exists())
                .andExpect(jsonPath("$.content[0].email").doesNotExist())
                .andExpect(jsonPath("$.content[0].userEmail").doesNotExist()).andReturn().getResponse().getContentAsString();

        // (the test fixtures happen to use the address inside the display name, so check field names, not values)
        assertThat(body).doesNotContain("\"email\"").doesNotContain("passwordHash").doesNotContain("\"password\"");
    }

    // ---- 3. cancelling --------------------------------------------------------------------------------------

    @Test
    void aUserCannotCancelAnotherUsersReservation() throws Exception {
        UUID bobs = bookOk(bobS, a1, at(2, "10:00"), at(2, "11:00"));

        postAs(carolS, "/api/v1/reservations/" + bobs + "/cancel", "{}").andExpect(status().isForbidden());

        assertThat(reservationRepository.findById(bobs).orElseThrow().isConfirmed()).isTrue();
    }

    // ---- 4. other organizations ------------------------------------------------------------------------------

    @Test
    void anAdministratorCannotAccessAnotherOrganizationsReservations() throws Exception {
        UUID inB = bookOk(yanS, b1, at(2, "10:00"), at(2, "11:00"));
        UUID inA = bookOk(bobS, a1, at(2, "12:00"), at(2, "13:00"));

        getAs(aliceS, "/api/v1/reservations/" + inB).andExpect(status().isForbidden());
        postAs(aliceS, "/api/v1/reservations/" + inB + "/cancel", "{}").andExpect(status().isForbidden());
        getAs(aliceS, "/api/v1/resources/" + b1 + "/reservations").andExpect(status().isForbidden());
        book(aliceS, b1, at(3, "10:00"), at(3, "11:00"), "cross-org-0001").andExpect(status().isForbidden());
        getAs(aliceS, "/api/v1/reservations/me").andExpect(jsonPath("$.content", hasSize(0)));
        getAs(aliceS, "/api/v1/resources/" + b1 + "/availability?date=" + day(2)).andExpect(status().isForbidden());
        // and the mirror image
        getAs(zedS, "/api/v1/reservations/" + inA).andExpect(status().isForbidden());
        postAs(zedS, "/api/v1/reservations/" + inA + "/cancel", "{}").andExpect(status().isForbidden());

        assertThat(reservationRepository.findById(inB).orElseThrow().isConfirmed()).isTrue();
        assertThat(reservationRepository.findById(inA).orElseThrow().isConfirmed()).isTrue();
    }

    @Test
    void administratorsSeeAllReservationsOfTheirOwnOrganization() throws Exception {
        UUID one = bookOk(bobS, a1, at(2, "10:00"), at(2, "11:00"));
        bookOk(carolS, a2, at(2, "10:00"), at(2, "11:00"));
        bookOk(yanS, b1, at(2, "10:00"), at(2, "11:00"));

        getAs(aliceS, "/api/v1/reservations/" + one).andExpect(status().isOk());
        getAs(aliceS, "/api/v1/resources/" + a1 + "/reservations").andExpect(jsonPath("$.content", hasSize(1)));
        getAs(aliceS, "/api/v1/resources/" + a2 + "/reservations").andExpect(jsonPath("$.content", hasSize(1)));
    }

    // ---- 5. inactive members --------------------------------------------------------------------------------

    @Test
    void anInactiveMemberCannotCreateBookingsAndLosesAccessToTheirHistory() throws Exception {
        UUID bobs = bookOk(bobS, a1, at(2, "10:00"), at(2, "11:00"));

        setMembership(orgA, bob, Role.USER, MembershipStatus.INACTIVE);

        book(bobS, a1, at(3, "10:00"), at(3, "11:00"), "inactive-0001").andExpect(status().isForbidden());
        getAs(bobS, "/api/v1/reservations/" + bobs).andExpect(status().isForbidden());
        getAs(bobS, "/api/v1/reservations/me").andExpect(jsonPath("$.content", hasSize(0)));
        // the reservation itself is untouched
        assertThat(reservationRepository.findById(bobs).orElseThrow().isConfirmed()).isTrue();
    }

    // ---- 6. resource managers are ordinary users when booking ---------------------------------------------------

    @Test
    void aResourceManagerIsBoundByTheSameBookingRulesAsEveryoneElse() throws Exception {
        book(danS, a1, at(2, "10:00"), at(2, "10:10"), "manager-0001").andExpect(status().isUnprocessableEntity());        // duration policy
        book(danS, a1, at(40, "10:00"), at(40, "11:00"), "manager-0002").andExpect(status().isUnprocessableEntity());      // advance window
        bookOk(danS, a1, at(2, "10:00"), at(2, "11:00"));
        book(danS, a1, at(2, "10:00"), at(2, "11:00"), "manager-0003").andExpect(status().isConflict());                   // no special priority
        book(bobS, a1, at(2, "10:30"), at(2, "11:30"), "manager-0004").andExpect(status().isConflict());
        // limit applies too
        bookOk(danS, a1, at(2, "12:00"), at(2, "13:00"));
        bookOk(danS, a1, at(2, "14:00"), at(2, "15:00"));
        book(danS, a1, at(2, "16:00"), at(2, "17:00"), "manager-0005").andExpect(status().isUnprocessableEntity());
    }

    @Test
    void aResourceManagerSeesTheReservationsOfTheirResourceOnlyAndCannotCancelThem() throws Exception {
        UUID onA1 = bookOk(bobS, a1, at(2, "10:00"), at(2, "11:00"));
        UUID onA2 = bookOk(bobS, a2, at(2, "10:00"), at(2, "11:00"));

        getAs(danS, "/api/v1/resources/" + a1 + "/reservations").andExpect(status().isOk()).andExpect(jsonPath("$.content", hasSize(1)));
        getAs(danS, "/api/v1/reservations/" + onA1).andExpect(status().isOk()).andExpect(jsonPath("$.canCancel").value(false));
        getAs(danS, "/api/v1/resources/" + a2 + "/reservations").andExpect(status().isForbidden());   // not assigned
        getAs(danS, "/api/v1/reservations/" + onA2).andExpect(status().isForbidden());
        getAs(erinS, "/api/v1/resources/" + a1 + "/reservations").andExpect(status().isForbidden());   // another manager
        getAs(erinS, "/api/v1/reservations/" + onA1).andExpect(status().isForbidden());
        postAs(danS, "/api/v1/reservations/" + onA1 + "/cancel", "{}").andExpect(status().isForbidden());
    }

    @Test
    void policiesAreReadableByMembersButWritableOnlyByAdministrators() throws Exception {
        String body = "{\"minDurationMinutes\":30,\"maxDurationMinutes\":120,\"slotMinutes\":30,\"maxAdvanceDays\":10,"
                + "\"minNoticeMinutes\":0,\"cancellationCutoffMinutes\":30,\"maxActivePerUser\":2}";

        getAs(bobS, "/api/v1/resources/" + a1 + "/reservation-policy").andExpect(status().isOk())
                .andExpect(jsonPath("$.defaults").value(true)).andExpect(jsonPath("$.maxDurationMinutes").value(240));
        for (MockHttpSession denied : new MockHttpSession[] { bobS, danS, erinS, zedS }) {   // user, manager, manager, other org
            mvc.perform(put("/api/v1/resources/" + a1 + "/reservation-policy").session(denied).with(csrf())
                    .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isForbidden());
        }
        assertThat(policyRepository.count()).isZero();

        mvc.perform(put("/api/v1/resources/" + a1 + "/reservation-policy").session(aliceS).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isOk())
                .andExpect(jsonPath("$.defaults").value(false)).andExpect(jsonPath("$.maxDurationMinutes").value(120));
        getAs(danS, "/api/v1/resources/" + a1 + "/reservation-policy").andExpect(jsonPath("$.maxActivePerUser").value(2));
        getAs(zedS, "/api/v1/resources/" + a1 + "/reservation-policy").andExpect(status().isForbidden());
    }

    @Test
    void policyUpdatesAreValidated() throws Exception {
        String url = "/api/v1/resources/" + a1 + "/reservation-policy";
        String template = "{\"minDurationMinutes\":%d,\"maxDurationMinutes\":%d,\"slotMinutes\":%d,\"maxAdvanceDays\":10,"
                + "\"minNoticeMinutes\":0,\"cancellationCutoffMinutes\":30,\"maxActivePerUser\":2}";
        mvc.perform(put(url).session(aliceS).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(template.formatted(120, 60, 30)))
                .andExpect(status().isUnprocessableEntity());                      // min > max
        mvc.perform(put(url).session(aliceS).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(template.formatted(45, 120, 30)))
                .andExpect(status().isUnprocessableEntity());                      // not multiples of the slot
        mvc.perform(put(url).session(aliceS).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(template.formatted(0, 120, 30)))
                .andExpect(status().isBadRequest());                               // out of range
        mvc.perform(put(url).session(aliceS).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
        assertThat(policyRepository.count()).isZero();
    }

    // ---- 7. forged ids ------------------------------------------------------------------------------------------

    @Test
    void forgedResourceAndReservationIdsNeverCrossTheTenantBoundary() throws Exception {
        UUID inB = bookOk(yanS, b1, at(2, "10:00"), at(2, "11:00"));

        book(bobS, b1, at(3, "10:00"), at(3, "11:00"), "forged-00001").andExpect(status().isForbidden());           // another organization's resource
        book(bobS, UUID.randomUUID(), at(3, "10:00"), at(3, "11:00"), "forged-00002").andExpect(status().isForbidden()); // unknown resource: same answer
        getAs(bobS, "/api/v1/reservations/" + inB).andExpect(status().isForbidden());
        getAs(bobS, "/api/v1/reservations/" + UUID.randomUUID()).andExpect(status().isForbidden());                   // unknown reservation: same answer
        getAs(bobS, "/api/v1/reservations/me?resourceId=" + b1).andExpect(jsonPath("$.content", hasSize(0)));
        getAs(bobS, "/api/v1/resources/" + b1 + "/reservations").andExpect(status().isForbidden());
        // the book request's resourceId, not any organization id, decides the tenant
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/reservations")
                .session(bobS).with(csrf()).header("Idempotency-Key", "forged-00003").contentType(MediaType.APPLICATION_JSON)
                .content("{\"resourceId\":\"" + b1 + "\",\"organizationId\":\"" + orgA + "\",\"start\":\"" + at(3, "10:00")
                        + "\",\"end\":\"" + at(3, "11:00") + "\"}")).andExpect(status().isForbidden());

        assertThat(reservationRepository.count()).isEqualTo(1);
    }

    @Test
    void everyReservationEndpointRequiresAuthentication() throws Exception {
        UUID id = bookOk(bobS, a1, at(2, "10:00"), at(2, "11:00"));

        mvc.perform(get("/api/v1/reservations/me")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/reservations/" + id)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/resources/" + a1 + "/reservations")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/resources/" + a1 + "/reservation-policy")).andExpect(status().isUnauthorized());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/reservations/" + id + "/cancel")
                .with(csrf())).andExpect(status().isUnauthorized());
    }

    // ---- history queries ------------------------------------------------------------------------------------------

    @Test
    void myReservationsCanBeFilteredAndPaged() throws Exception {
        UUID upcoming = bookOk(bobS, a1, at(2, "10:00"), at(2, "11:00"));
        UUID later = bookOk(bobS, a2, at(3, "10:00"), at(3, "11:00"));
        UUID cancelled = bookOk(bobS, a2, at(4, "10:00"), at(4, "11:00"));
        postAs(bobS, "/api/v1/reservations/" + cancelled + "/cancel", "{}").andExpect(status().isOk());
        UUID past = insertConfirmed(orgA, a1, bob, java.time.Instant.now().minusSeconds(7200), java.time.Instant.now().minusSeconds(3600));

        getAs(bobS, "/api/v1/reservations/me?view=UPCOMING").andExpect(jsonPath("$.content[*].id", contains(upcoming.toString(), later.toString())));
        getAs(bobS, "/api/v1/reservations/me?view=PAST").andExpect(jsonPath("$.content[*].id", contains(past.toString())));
        getAs(bobS, "/api/v1/reservations/me?view=CANCELLED").andExpect(jsonPath("$.content[*].id", contains(cancelled.toString())));
        getAs(bobS, "/api/v1/reservations/me").andExpect(jsonPath("$.totalElements").value(4));
        getAs(bobS, "/api/v1/reservations/me?resourceId=" + a2).andExpect(jsonPath("$.totalElements").value(2));
        getAs(bobS, "/api/v1/reservations/me?view=ALL&size=2&page=1").andExpect(jsonPath("$.content", hasSize(2)))
                .andExpect(jsonPath("$.totalPages").value(2));
        getAs(bobS, "/api/v1/reservations/me?from=" + day(3) + "T00:00:00Z&to=" + day(4) + "T00:00:00Z")
                .andExpect(jsonPath("$.content[*].id", contains(later.toString())));
        getAs(bobS, "/api/v1/reservations/me?view=SOMETHING").andExpect(status().isBadRequest());
    }
}
