package com.slotwise.organization;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.mock.web.MockHttpSession;

import com.slotwise.organization.dto.CreateOrganizationRequest;
import com.slotwise.support.ApiIntegrationTest;

class OrganizationApiIT extends ApiIntegrationTest {

    private String orgUrl(UUID organizationId) {
        return "/api/v1/organizations/" + organizationId;
    }

    private String memberUrl(UUID organizationId, UUID userId) {
        return orgUrl(organizationId) + "/members/" + userId;
    }

    private int activeAdmins(UUID organizationId) {
        return jdbc.queryForObject("select count(*) from organization_members where organization_id = ? "
                + "and role = 'ADMIN' and status = 'ACTIVE'", Integer.class, organizationId);
    }

    @Test
    void creatingAnOrganizationMakesTheCreatorItsActiveAdministrator() throws Exception {
        UUID alice = registerUser("alice@example.com");
        MockHttpSession session = login("alice@example.com");

        postAs(session, "/api/v1/organizations",
                "{\"name\":\"North Labs\",\"slug\":\"north-labs\",\"description\":\"Computing labs\"}")
                .andExpect(status().isCreated())
                .andExpect(header().exists("Location"))
                .andExpect(jsonPath("$.slug").value("north-labs"))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.myRole").value("ADMIN"));

        List<String> memberships = jdbc.queryForList(
                "select role || '/' || status from organization_members where user_id = ?", String.class, alice);
        assertThat(memberships).containsExactly("ADMIN/ACTIVE");
    }

    @Test
    void duplicateSlugIsAConflict() throws Exception {
        UUID alice = registerUser("alice@example.com");
        createOrganization(alice, "north-labs");
        registerUser("bob@example.com");
        MockHttpSession bob = login("bob@example.com");

        postAs(bob, "/api/v1/organizations", "{\"name\":\"Other\",\"slug\":\"north-labs\"}")
                .andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("select count(*) from organizations", Integer.class)).isEqualTo(1);
    }

    @Test
    void invalidSlugsAreRejected() throws Exception {
        registerUser("alice@example.com");
        MockHttpSession session = login("alice@example.com");

        for (String slug : List.of("UPPER", "has space", "-leading", "trailing-", "double--hyphen", "ab", "x".repeat(64))) {
            postAs(session, "/api/v1/organizations", "{\"name\":\"X\",\"slug\":\"" + slug + "\"}")
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors.slug").exists());
        }
    }

    @Test
    void organizationCreationIsAtomicWhenTheMembershipCannotBeStored() {
        // The creator id does not exist, so the membership insert violates its foreign key.
        assertThatThrownBy(() -> organizationService.create(UUID.randomUUID(),
                new CreateOrganizationRequest("Ghost", "ghost-org", null)))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThat(jdbc.queryForObject("select count(*) from organizations", Integer.class)).isZero();
    }

    @Test
    void aUserCanBelongToSeveralOrganizationsWithDifferentRoles() throws Exception {
        UUID alice = registerUser("alice@example.com");
        UUID bob = registerUser("bob@example.com");
        UUID aliceOrg = createOrganization(alice, "alice-org");
        UUID bobOrg = createOrganization(bob, "bob-org");
        addMember(bobOrg, alice, Role.USER);

        MockHttpSession session = login("alice@example.com");

        getAs(session, "/api/v1/organizations").andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[?(@.organizationSlug=='alice-org')].role").value("ADMIN"))
                .andExpect(jsonPath("$[?(@.organizationSlug=='bob-org')].role").value("USER"));
        getAs(session, orgUrl(aliceOrg)).andExpect(jsonPath("$.myRole").value("ADMIN"));
        getAs(session, orgUrl(bobOrg)).andExpect(jsonPath("$.myRole").value("USER"));
    }

    @Test
    void membershipIsUniquePerUserAndOrganizationInTheDatabase() {
        UUID alice = registerUser("alice@example.com");
        UUID org = createOrganization(alice, "alice-org");

        assertThatThrownBy(() -> addMember(org, alice, Role.USER)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("insert into organization_members (organization_id, user_id, role) "
                + "values (?, ?, 'USER')", org, alice)).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void databaseRejectsUnknownRolesStatusesAndSlugs() {
        UUID alice = registerUser("alice@example.com");
        UUID org = createOrganization(alice, "alice-org");
        UUID bob = registerUser("bob@example.com");

        assertThatThrownBy(() -> jdbc.update("insert into organization_members (organization_id, user_id, role) "
                + "values (?, ?, 'SUPERUSER')", org, bob)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("insert into organization_members (organization_id, user_id, role, status) "
                + "values (?, ?, 'USER', 'BANNED')", org, bob)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("insert into organizations (name, slug) values ('X', 'Bad Slug')"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("insert into users (email, password_hash, full_name, status) "
                + "values ('z@example.com', 'x', 'Z', 'GHOST')")).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void anAdministratorAddsAnExistingUserByEmail() throws Exception {
        UUID alice = registerUser("alice@example.com");
        UUID org = createOrganization(alice, "alice-org");
        registerUser("bob@example.com");
        MockHttpSession session = login("alice@example.com");

        postAs(session, orgUrl(org) + "/members", "{\"email\":\" BOB@example.com\",\"role\":\"RESOURCE_MANAGER\"}")
                .andExpect(status().isCreated()).andExpect(jsonPath("$.role").value("RESOURCE_MANAGER"))
                .andExpect(jsonPath("$.status").value("ACTIVE"));
        postAs(session, orgUrl(org) + "/members", "{\"email\":\"bob@example.com\",\"role\":\"USER\"}")
                .andExpect(status().isConflict());
        postAs(session, orgUrl(org) + "/members", "{\"email\":\"nobody@example.com\",\"role\":\"USER\"}")
                .andExpect(status().isNotFound());
        getAs(session, orgUrl(org) + "/members").andExpect(jsonPath("$.content", hasSize(2)))
                .andExpect(jsonPath("$.content[0].passwordHash").doesNotExist());
    }

    @Test
    void anAdministratorChangesRolesAndTheChangeIsPersisted() throws Exception {
        UUID alice = registerUser("alice@example.com");
        UUID bob = registerUser("bob@example.com");
        UUID org = createOrganization(alice, "alice-org");
        addMember(org, bob, Role.USER);
        MockHttpSession session = login("alice@example.com");

        patchAs(session, memberUrl(org, bob) + "/role", "{\"role\":\"RESOURCE_MANAGER\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.role").value("RESOURCE_MANAGER"));

        assertThat(jdbc.queryForObject("select role from organization_members where user_id = ?", String.class, bob))
                .isEqualTo("RESOURCE_MANAGER");
        patchAs(session, memberUrl(org, bob) + "/role", "{\"role\":\"SUPERUSER\"}").andExpect(status().isBadRequest());
        patchAs(session, memberUrl(org, bob) + "/role", "{}").andExpect(status().isBadRequest());
    }

    @Test
    void membershipsCanBeDeactivatedReactivatedAndRemoved() throws Exception {
        UUID alice = registerUser("alice@example.com");
        UUID bob = registerUser("bob@example.com");
        UUID org = createOrganization(alice, "alice-org");
        addMember(org, bob, Role.USER);
        MockHttpSession session = login("alice@example.com");

        patchAs(session, memberUrl(org, bob) + "/status", "{\"status\":\"INACTIVE\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("INACTIVE"));
        patchAs(session, memberUrl(org, bob) + "/status", "{\"status\":\"ACTIVE\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACTIVE"));
        deleteAs(session, memberUrl(org, bob)).andExpect(status().isNoContent());

        assertThat(memberRepository.existsByOrganizationIdAndUserId(org, bob)).isFalse();
        deleteAs(session, memberUrl(org, bob)).andExpect(status().isNotFound());
    }

    @Test
    void theLastActiveAdministratorCannotDemoteDeactivateOrRemoveThemselves() throws Exception {
        UUID alice = registerUser("alice@example.com");
        UUID org = createOrganization(alice, "alice-org");
        MockHttpSession session = login("alice@example.com");

        patchAs(session, memberUrl(org, alice) + "/role", "{\"role\":\"USER\"}").andExpect(status().isUnprocessableEntity());
        patchAs(session, memberUrl(org, alice) + "/status", "{\"status\":\"INACTIVE\"}")
                .andExpect(status().isUnprocessableEntity());
        deleteAs(session, memberUrl(org, alice)).andExpect(status().isUnprocessableEntity());

        assertThat(activeAdmins(org)).isEqualTo(1);
    }

    @Test
    void protectionLiftsOnceAnotherActiveAdministratorExists() throws Exception {
        UUID alice = registerUser("alice@example.com");
        UUID bob = registerUser("bob@example.com");
        UUID org = createOrganization(alice, "alice-org");
        addMember(org, bob, Role.ADMIN);
        MockHttpSession session = login("alice@example.com");

        patchAs(session, memberUrl(org, alice) + "/role", "{\"role\":\"USER\"}").andExpect(status().isOk());

        assertThat(activeAdmins(org)).isEqualTo(1);
        // Alice lost her admin rights by stepping down, so she can no longer administer.
        getAs(session, orgUrl(org) + "/members").andExpect(status().isForbidden());
    }

    @Test
    void inactiveAdministratorsDoNotSatisfyTheLastAdministratorRule() throws Exception {
        UUID alice = registerUser("alice@example.com");
        UUID bob = registerUser("bob@example.com");
        UUID org = createOrganization(alice, "alice-org");
        addMember(org, bob, Role.ADMIN);
        MockHttpSession session = login("alice@example.com");
        patchAs(session, memberUrl(org, bob) + "/status", "{\"status\":\"INACTIVE\"}").andExpect(status().isOk());

        // Bob is an inactive admin, so Alice is effectively the only one.
        patchAs(session, memberUrl(org, alice) + "/role", "{\"role\":\"USER\"}").andExpect(status().isUnprocessableEntity());
    }

    @Test
    void administratorsDemotingEachOtherConcurrentlyCannotLeaveTheOrganizationWithoutAdministrator() throws Exception {
        UUID alice = registerUser("alice@example.com");
        UUID bob = registerUser("bob@example.com");
        UUID org = createOrganization(alice, "alice-org");
        addMember(org, bob, Role.ADMIN);
        MockHttpSession aliceSession = login("alice@example.com");
        MockHttpSession bobSession = login("bob@example.com");

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        Future<Integer> aliceDemotesBob = pool.submit(() -> {
            start.await();
            return patchAs(aliceSession, memberUrl(org, bob) + "/role", "{\"role\":\"USER\"}").andReturn()
                    .getResponse().getStatus();
        });
        Future<Integer> bobDemotesAlice = pool.submit(() -> {
            start.await();
            return patchAs(bobSession, memberUrl(org, alice) + "/role", "{\"role\":\"USER\"}").andReturn()
                    .getResponse().getStatus();
        });
        start.countDown();
        List<Integer> statuses = List.of(aliceDemotesBob.get(), bobDemotesAlice.get());
        pool.shutdown();

        assertThat(activeAdmins(org)).as("statuses were %s", statuses).isGreaterThanOrEqualTo(1);
    }
}
