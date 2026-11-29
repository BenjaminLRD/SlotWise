package com.slotwise.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;

import com.slotwise.identity.User;
import com.slotwise.identity.UserStatus;
import com.slotwise.organization.OrganizationMember;
import com.slotwise.organization.Role;
import com.slotwise.support.ApiIntegrationTest;

/**
 * Proves tenant isolation and role enforcement end to end (HTTP, security chain, method security, PostgreSQL).
 *
 * <pre>
 * Organization A: alice ADMIN, carol RESOURCE_MANAGER, dave USER
 * Organization B: bob ADMIN
 * </pre>
 */
class TenantIsolationIT extends ApiIntegrationTest {

    private UUID alice;
    private UUID bob;
    private UUID carol;
    private UUID dave;
    private UUID orgA;
    private UUID orgB;
    private MockHttpSession aliceSession;
    private MockHttpSession bobSession;
    private MockHttpSession carolSession;
    private MockHttpSession daveSession;

    @BeforeEach
    void fixtures() throws Exception {
        alice = registerUser("alice@example.com");
        bob = registerUser("bob@example.com");
        carol = registerUser("carol@example.com");
        dave = registerUser("dave@example.com");
        orgA = createOrganization(alice, "org-a");
        orgB = createOrganization(bob, "org-b");
        addMember(orgA, carol, Role.RESOURCE_MANAGER);
        addMember(orgA, dave, Role.USER);
        aliceSession = login("alice@example.com");
        bobSession = login("bob@example.com");
        carolSession = login("carol@example.com");
        daveSession = login("dave@example.com");
    }

    private static String org(UUID id) {
        return "/api/v1/organizations/" + id;
    }

    private static String member(UUID organizationId, UUID userId) {
        return org(organizationId) + "/members/" + userId;
    }

    // 1. User A cannot view or manage User B's private data -----------------------------------------

    @Test
    void thereIsNoEndpointToReadAnotherUsersProfileAndMeAlwaysReturnsTheCaller() throws Exception {
        getAs(aliceSession, "/api/v1/users/me").andExpect(jsonPath("$.email").value("alice@example.com"));
        getAs(bobSession, "/api/v1/users/me").andExpect(jsonPath("$.email").value("bob@example.com"));

        getAs(aliceSession, "/api/v1/users/" + bob).andExpect(status().is4xxClientError())
                .andExpect(content().string(not(containsString("bob@example.com"))));
    }

    @Test
    void updatingMyProfileNeverTouchesAnotherUser() throws Exception {
        patchAs(aliceSession, "/api/v1/users/me",
                "{\"fullName\":\"Alice Renamed\",\"id\":\"" + bob + "\",\"email\":\"bob@example.com\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(alice.toString()));

        assertThat(jdbc.queryForObject("select full_name from users where id = ?", String.class, bob))
                .isEqualTo("User bob@example.com");
        assertThat(jdbc.queryForObject("select email from users where id = ?", String.class, alice))
                .isEqualTo("alice@example.com");
    }

    @Test
    void anAdministratorOfOneOrganizationCannotManageAUserWhoOnlyBelongsToAnother() throws Exception {
        // Bob is not a member of org A; addressing him through org A's URL finds nothing and changes nothing.
        patchAs(aliceSession, member(orgA, bob) + "/role", "{\"role\":\"USER\"}").andExpect(status().isNotFound());
        patchAs(aliceSession, member(orgA, bob) + "/status", "{\"status\":\"INACTIVE\"}").andExpect(status().isNotFound());
        deleteAs(aliceSession, member(orgA, bob)).andExpect(status().isNotFound());

        assertThat(jdbc.queryForObject("select role || '/' || status from organization_members "
                + "where user_id = ? and organization_id = ?", String.class, bob, orgB)).isEqualTo("ADMIN/ACTIVE");
    }

    // 2. An administrator of Organization A cannot administer Organization B ------------------------

    @Test
    void anAdministratorCannotUseAnotherOrganizationsAdminEndpoints() throws Exception {
        getAs(aliceSession, org(orgB)).andExpect(status().isForbidden());
        patchAs(aliceSession, org(orgB), "{\"name\":\"Hijacked\"}").andExpect(status().isForbidden());
        getAs(aliceSession, org(orgB) + "/members").andExpect(status().isForbidden());
        postAs(aliceSession, org(orgB) + "/members", "{\"email\":\"carol@example.com\",\"role\":\"ADMIN\"}")
                .andExpect(status().isForbidden());
        patchAs(aliceSession, member(orgB, bob) + "/role", "{\"role\":\"USER\"}").andExpect(status().isForbidden());
        patchAs(aliceSession, member(orgB, bob) + "/status", "{\"status\":\"INACTIVE\"}").andExpect(status().isForbidden());
        deleteAs(aliceSession, member(orgB, bob)).andExpect(status().isForbidden());

        assertThat(jdbc.queryForObject("select name from organizations where id = ?", String.class, orgB))
                .isEqualTo("Org org-b");
        assertThat(memberRepository.existsByOrganizationIdAndUserId(orgB, bob)).isTrue();
    }

    @Test
    void forbiddenAnswersDoNotRevealWhetherTheOrganizationExists() throws Exception {
        String realButForeign = getAs(aliceSession, org(orgB)).andExpect(status().isForbidden()).andReturn()
                .getResponse().getContentAsString();
        String nonexistent = getAs(aliceSession, org(UUID.randomUUID())).andExpect(status().isForbidden()).andReturn()
                .getResponse().getContentAsString();

        assertThat(realButForeign).isEqualTo(nonexistent);
    }

    // 3. A resource manager cannot perform administrator-only actions -------------------------------

    @Test
    void aResourceManagerCanReadTheOrganizationButCannotAdministerIt() throws Exception {
        getAs(carolSession, org(orgA)).andExpect(status().isOk()).andExpect(jsonPath("$.myRole").value("RESOURCE_MANAGER"));

        patchAs(carolSession, org(orgA), "{\"name\":\"Renamed\"}").andExpect(status().isForbidden());
        getAs(carolSession, org(orgA) + "/members").andExpect(status().isForbidden());
        postAs(carolSession, org(orgA) + "/members", "{\"email\":\"bob@example.com\",\"role\":\"USER\"}")
                .andExpect(status().isForbidden());
        patchAs(carolSession, member(orgA, dave) + "/role", "{\"role\":\"ADMIN\"}").andExpect(status().isForbidden());
        patchAs(carolSession, member(orgA, carol) + "/role", "{\"role\":\"ADMIN\"}").andExpect(status().isForbidden());
        deleteAs(carolSession, member(orgA, dave)).andExpect(status().isForbidden());

        assertThat(roleOf(carol, orgA)).isEqualTo(Role.RESOURCE_MANAGER);
        assertThat(roleOf(dave, orgA)).isEqualTo(Role.USER);
    }

    // 4. A normal user cannot change their own role -------------------------------------------------

    @Test
    void anOrdinaryUserCannotPromoteThemselves() throws Exception {
        patchAs(daveSession, member(orgA, dave) + "/role", "{\"role\":\"ADMIN\"}").andExpect(status().isForbidden());
        patchAs(daveSession, member(orgA, dave) + "/status", "{\"status\":\"ACTIVE\"}").andExpect(status().isForbidden());
        postAs(daveSession, org(orgA) + "/members", "{\"email\":\"dave@example.com\",\"role\":\"ADMIN\"}")
                .andExpect(status().isForbidden());

        assertThat(roleOf(dave, orgA)).isEqualTo(Role.USER);
    }

    // 5. A user cannot forge a different organization ID --------------------------------------------

    @Test
    void anOrdinaryUserGainsNothingByPlacingAnotherOrganizationsIdInTheUrl() throws Exception {
        getAs(daveSession, org(orgA)).andExpect(status().isOk());
        getAs(daveSession, org(orgB)).andExpect(status().isForbidden());
        getAs(daveSession, org(orgB) + "/members").andExpect(status().isForbidden());
        patchAs(daveSession, member(orgB, bob) + "/role", "{\"role\":\"USER\"}").andExpect(status().isForbidden());
    }

    @Test
    void organizationIdsInRequestBodiesAreIgnored() throws Exception {
        // Dave tries to smuggle orgB into the body while using orgA's URL; he is still only a USER of orgA.
        postAs(daveSession, org(orgA) + "/members",
                "{\"email\":\"carol@example.com\",\"role\":\"ADMIN\",\"organizationId\":\"" + orgB + "\"}")
                .andExpect(status().isForbidden());
        patchAs(aliceSession, org(orgA), "{\"name\":\"Renamed A\",\"organizationId\":\"" + orgB + "\",\"slug\":\"stolen\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.slug").value("org-a"));

        assertThat(jdbc.queryForObject("select name from organizations where id = ?", String.class, orgB))
                .isEqualTo("Org org-b");
    }

    @Test
    void myOrganizationListContainsOnlyMyOwnMemberships() throws Exception {
        getAs(daveSession, "/api/v1/organizations").andExpect(status().isOk())
                .andExpect(content().string(containsString("org-a"))).andExpect(content().string(not(containsString("org-b"))));
        getAs(bobSession, "/api/v1/organizations").andExpect(content().string(not(containsString("org-a"))));
    }

    // 6. Unauthenticated requests cannot reach protected endpoints ----------------------------------

    @Test
    void anonymousCallersAreRejectedEverywhereUnderTheApi() throws Exception {
        getAs(null, org(orgA)).andExpect(status().isUnauthorized());
        getAs(null, org(orgA) + "/members").andExpect(status().isUnauthorized());
        patchAs(null, org(orgA), "{\"name\":\"X\"}").andExpect(status().isUnauthorized());
        patchAs(null, member(orgA, dave) + "/role", "{\"role\":\"ADMIN\"}").andExpect(status().isUnauthorized());
        deleteAs(null, member(orgA, dave)).andExpect(status().isUnauthorized());
        getAs(null, "/api/v1/users/me").andExpect(status().isUnauthorized());
        postAs(null, "/api/v1/users/me/change-password", "{}").andExpect(status().isUnauthorized());
    }

    // 7. Disabled users and inactive memberships lose their privileges ------------------------------

    @Test
    void deactivatingAMembershipRemovesItsPrivilegesImmediately() throws Exception {
        UUID frank = registerUser("frank@example.com");
        addMember(orgA, frank, Role.ADMIN);
        MockHttpSession frankSession = login("frank@example.com");
        getAs(frankSession, org(orgA) + "/members").andExpect(status().isOk());

        patchAs(aliceSession, member(orgA, frank) + "/status", "{\"status\":\"INACTIVE\"}").andExpect(status().isOk());

        // Same session, no re-login: the very next request is denied, for reading as well as administering.
        getAs(frankSession, org(orgA) + "/members").andExpect(status().isForbidden());
        getAs(frankSession, org(orgA)).andExpect(status().isForbidden());
        patchAs(frankSession, member(orgA, dave) + "/role", "{\"role\":\"ADMIN\"}").andExpect(status().isForbidden());
    }

    @Test
    void aRoleDowngradeTakesEffectWithoutANewLogin() throws Exception {
        patchAs(aliceSession, member(orgA, carol) + "/role", "{\"role\":\"USER\"}").andExpect(status().isOk());

        getAs(carolSession, org(orgA)).andExpect(jsonPath("$.myRole").value("USER"));
    }

    @Test
    void aDisabledAccountLosesAllPrivilegesAndItsSession() throws Exception {
        User user = userRepository.findById(alice).orElseThrow();
        user.changeStatus(UserStatus.DISABLED);
        userRepository.saveAndFlush(user);

        getAs(aliceSession, org(orgA)).andExpect(status().isUnauthorized());
        getAs(aliceSession, org(orgA) + "/members").andExpect(status().isUnauthorized());
    }

    @Test
    void membersOfASuspendedOrganizationHaveNoPrivilegesThere() throws Exception {
        jdbc.update("update organizations set status = 'SUSPENDED' where id = ?", orgA);

        getAs(aliceSession, org(orgA)).andExpect(status().isForbidden());
        getAs(aliceSession, org(orgA) + "/members").andExpect(status().isForbidden());
        getAs(bobSession, org(orgB)).andExpect(status().isOk());
    }

    private Role roleOf(UUID userId, UUID organizationId) {
        return memberRepository.findInOrganization(organizationId, userId).map(OrganizationMember::getRole).orElseThrow();
    }
}
