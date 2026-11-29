package com.slotwise.resource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.DayOfWeek;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;

import com.slotwise.organization.MembershipStatus;
import com.slotwise.organization.Role;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

/**
 * Tenant isolation and role rules for the resource module.
 *
 * <pre>
 * Organization A: alice = ADMIN, bob = RESOURCE_MANAGER (assigned to a1), carol = RESOURCE_MANAGER (assigned to a2),
 *                 dave = USER.   Resources a1, a2.
 * Organization B: eve = ADMIN.   Resource b1.
 * </pre>
 */
class ResourceAuthorizationIT extends ResourceIntegrationTest {

    private UUID alice, bob, carol, dave, eve;
    private UUID orgA, orgB, a1, a2, b1;
    private MockHttpSession aliceS, bobS, carolS, daveS, eveS;

    @BeforeEach
    void fixtures() throws Exception {
        alice = registerUser("alice@example.com");
        bob = registerUser("bob@example.com");
        carol = registerUser("carol@example.com");
        dave = registerUser("dave@example.com");
        eve = registerUser("eve@example.com");
        orgA = createOrganization(alice, "org-a");
        orgB = createOrganization(eve, "org-b");
        addMember(orgA, bob, Role.RESOURCE_MANAGER);
        addMember(orgA, carol, Role.RESOURCE_MANAGER);
        addMember(orgA, dave, Role.USER);
        a1 = createResource(orgA, "A1");
        a2 = createResource(orgA, "A2");
        b1 = createResource(orgB, "B1");
        assign(orgA, a1, bob);
        assign(orgA, a2, carol);
        aliceS = login("alice@example.com");
        bobS = login("bob@example.com");
        carolS = login("carol@example.com");
        daveS = login("dave@example.com");
        eveS = login("eve@example.com");
    }

    // ---- 1. administrator of A versus the resources of B ------------------------------------------

    @Test
    void anAdministratorOfOrganizationACannotManageOrganizationBsResources() throws Exception {
        UUID maintenanceB = addMaintenance(b1, "2026-06-10T10:00:00Z", "2026-06-10T11:00:00Z", "Private");

        getAs(aliceS, "/api/v1/resources/" + b1).andExpect(status().isForbidden());
        getAs(aliceS, "/api/v1/resources/" + b1 + "/availability?date=2026-06-10").andExpect(status().isForbidden());
        getAs(aliceS, "/api/v1/resources/" + b1 + "/schedule").andExpect(status().isForbidden());
        patchAs(aliceS, "/api/v1/resources/" + b1, "{\"name\":\"Hijacked\"}").andExpect(status().isForbidden());
        patchAs(aliceS, "/api/v1/resources/" + b1 + "/status", "{\"status\":\"INACTIVE\"}").andExpect(status().isForbidden());
        mvc.perform(put("/api/v1/resources/" + b1 + "/schedule").session(aliceS).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(weekJson(openDayJson("MONDAY", "09:00-18:00"))))
                .andExpect(status().isForbidden());
        getAs(aliceS, "/api/v1/resources/" + b1 + "/maintenance").andExpect(status().isForbidden());
        postAs(aliceS, "/api/v1/resources/" + b1 + "/maintenance",
                json("start", "2026-07-01T10:00", "end", "2026-07-01T11:00", "reason", "x")).andExpect(status().isForbidden());
        patchAs(aliceS, "/api/v1/resources/" + b1 + "/maintenance/" + maintenanceB, json("reason", "x")).andExpect(status().isForbidden());
        deleteAs(aliceS, "/api/v1/resources/" + b1 + "/maintenance/" + maintenanceB).andExpect(status().isForbidden());
        getAs(aliceS, "/api/v1/resources/" + b1 + "/managers").andExpect(status().isForbidden());
        postAs(aliceS, "/api/v1/resources/" + b1 + "/managers", json("userId", bob.toString())).andExpect(status().isForbidden());
        deleteAs(aliceS, "/api/v1/resources/" + b1 + "/managers/" + bob).andExpect(status().isForbidden());
        postAs(aliceS, "/api/v1/organizations/" + orgB + "/resources", createBody("Planted", "Lab", 5, "UTC"))
                .andExpect(status().isForbidden());
        getAs(aliceS, "/api/v1/organizations/" + orgB + "/resource-categories").andExpect(status().isForbidden());

        assertThat(resourceRepository.findById(b1).orElseThrow().getName()).isEqualTo("B1");
        assertThat(resourceRepository.findById(b1).orElseThrow().getStatus()).isEqualTo(ResourceStatus.ACTIVE);
        assertThat(jdbc.queryForObject("select count(*) from resources where organization_id = ?", Integer.class, orgB)).isEqualTo(1);
        assertThat(maintenanceRepository.findById(maintenanceB).orElseThrow().isCancelled()).isFalse();
    }

    // ---- 2. a manager versus resources assigned to someone else -----------------------------------

    @Test
    void aManagerCannotManageAResourceAssignedToAnotherManager() throws Exception {
        patchAs(bobS, "/api/v1/resources/" + a1, "{\"capacity\":99}").andExpect(status().isOk());

        patchAs(bobS, "/api/v1/resources/" + a2, "{\"capacity\":99}").andExpect(status().isForbidden());
        patchAs(bobS, "/api/v1/resources/" + a2 + "/status", "{\"status\":\"UNDER_MAINTENANCE\"}").andExpect(status().isForbidden());
        mvc.perform(put("/api/v1/resources/" + a2 + "/schedule").session(bobS).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(weekJson(openDayJson("MONDAY", "09:00-18:00"))))
                .andExpect(status().isForbidden());
        postAs(bobS, "/api/v1/resources/" + a2 + "/maintenance",
                json("start", "2026-07-01T10:00", "end", "2026-07-01T11:00", "reason", "x")).andExpect(status().isForbidden());
        getAs(bobS, "/api/v1/resources/" + a2 + "/maintenance").andExpect(status().isForbidden());
        getAs(bobS, "/api/v1/resources/" + a2 + "/managers").andExpect(status().isForbidden());

        // ...but bob can still browse it like any member.
        getAs(bobS, "/api/v1/resources/" + a2).andExpect(status().isOk()).andExpect(jsonPath("$.canManage").value(false));
        assertThat(resourceRepository.findById(a2).orElseThrow().getCapacity()).isEqualTo(20);
    }

    @Test
    void anAssignedManagerManagesTheirResourcesFully() throws Exception {
        mvc.perform(put("/api/v1/resources/" + a1 + "/schedule").session(bobS).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(weekJson(openDayJson("MONDAY", "09:00-18:00"))))
                .andExpect(status().isOk());
        postAs(bobS, "/api/v1/resources/" + a1 + "/maintenance",
                json("start", "2026-07-01T10:00", "end", "2026-07-01T11:00", "reason", "Cleaning")).andExpect(status().isCreated());
        getAs(bobS, "/api/v1/resources/" + a1 + "/maintenance").andExpect(status().isOk()). andExpect(jsonPath("$.content", hasSize(1)));
        getAs(bobS, "/api/v1/resources/" + a1 + "/managers").andExpect(status().isOk()).andExpect(jsonPath("$[0].fullName").exists());
        getAs(bobS, "/api/v1/resources/" + a1).andExpect(jsonPath("$.canManage").value(true));
    }

    @Test
    void managersSeeAsManageableOnlyTheResourcesAssignedToThem() throws Exception {
        getAs(bobS, "/api/v1/resources?manageable=true").andExpect(jsonPath("$.content[*].name", contains("A1")));
        getAs(carolS, "/api/v1/resources?manageable=true").andExpect(jsonPath("$.content[*].name", contains("A2")));
        getAs(aliceS, "/api/v1/resources?manageable=true").andExpect(jsonPath("$.content[*].name", contains("A1", "A2")));
        getAs(daveS, "/api/v1/resources?manageable=true").andExpect(jsonPath("$.content", hasSize(0)));
        getAs(bobS, "/api/v1/resources").andExpect(jsonPath("$.content", hasSize(2)));
    }

    @Test
    void managersCanToggleMaintenanceStatusButNotDeactivate() throws Exception {
        patchAs(bobS, "/api/v1/resources/" + a1 + "/status", "{\"status\":\"UNDER_MAINTENANCE\"}").andExpect(status().isOk());
        patchAs(bobS, "/api/v1/resources/" + a1 + "/status", "{\"status\":\"ACTIVE\"}").andExpect(status().isOk());

        patchAs(bobS, "/api/v1/resources/" + a1 + "/status", "{\"status\":\"INACTIVE\"}").andExpect(status().isForbidden());
        setStatus(a1, ResourceStatus.INACTIVE);
        patchAs(bobS, "/api/v1/resources/" + a1 + "/status", "{\"status\":\"ACTIVE\"}").andExpect(status().isForbidden());

        assertThat(resourceRepository.findById(a1).orElseThrow().getStatus()).isEqualTo(ResourceStatus.INACTIVE);
    }

    @Test
    void anInactiveResourceIsVisibleOnlyToThoseWhoManageIt() throws Exception {
        setStatus(a2, ResourceStatus.INACTIVE);

        getAs(carolS, "/api/v1/resources/" + a2).andExpect(status().isOk());
        getAs(aliceS, "/api/v1/resources/" + a2).andExpect(status().isOk());
        getAs(bobS, "/api/v1/resources/" + a2).andExpect(status().isNotFound());
        getAs(daveS, "/api/v1/resources/" + a2).andExpect(status().isNotFound());
        getAs(bobS, "/api/v1/resources").andExpect(jsonPath("$.content[*].name", contains("A1")));
        getAs(carolS, "/api/v1/resources").andExpect(jsonPath("$.content[*].name", contains("A1", "A2")));
    }

    // ---- 3. ordinary users ---------------------------------------------------------------------------

    @Test
    void anOrdinaryUserCanBrowseButNeverCreateOrModify() throws Exception {
        getAs(daveS, "/api/v1/resources/" + a1).andExpect(status().isOk()).andExpect(jsonPath("$.canManage").value(false));
        getAs(daveS, "/api/v1/resources/" + a1 + "/availability?date=2026-06-10").andExpect(status().isOk());
        getAs(daveS, "/api/v1/resources/" + a1 + "/schedule").andExpect(status().isOk());

        postAs(daveS, "/api/v1/organizations/" + orgA + "/resources", createBody("Mine", "Lab", 5, "UTC")).andExpect(status().isForbidden());
        patchAs(daveS, "/api/v1/resources/" + a1, "{\"name\":\"Mine\"}").andExpect(status().isForbidden());
        patchAs(daveS, "/api/v1/resources/" + a1 + "/status", "{\"status\":\"INACTIVE\"}").andExpect(status().isForbidden());
        mvc.perform(put("/api/v1/resources/" + a1 + "/schedule").session(daveS).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(weekJson(openDayJson("MONDAY", "09:00-18:00"))))
                .andExpect(status().isForbidden());
        postAs(daveS, "/api/v1/resources/" + a1 + "/maintenance",
                json("start", "2026-07-01T10:00", "end", "2026-07-01T11:00", "reason", "x")).andExpect(status().isForbidden());
        getAs(daveS, "/api/v1/resources/" + a1 + "/maintenance").andExpect(status().isForbidden());
        getAs(daveS, "/api/v1/resources/" + a1 + "/managers").andExpect(status().isForbidden());
        postAs(daveS, "/api/v1/resources/" + a1 + "/managers", json("userId", dave.toString())).andExpect(status().isForbidden());

        assertThat(resourceRepository.count()).isEqualTo(3);
        assertThat(resourceRepository.findById(a1).orElseThrow().getName()).isEqualTo("A1");
    }

    // ---- 4. inactive membership, demotion, suspension ----------------------------------------------

    @Test
    void anInactiveMembershipLosesAllResourceAccess() throws Exception {
        getAs(daveS, "/api/v1/resources/" + a1).andExpect(status().isOk());

        setMembership(orgA, dave, Role.USER, MembershipStatus.INACTIVE);

        getAs(daveS, "/api/v1/resources/" + a1).andExpect(status().isForbidden());
        getAs(daveS, "/api/v1/resources/" + a1 + "/availability?date=2026-06-10").andExpect(status().isForbidden());
        getAs(daveS, "/api/v1/resources").andExpect(jsonPath("$.content", hasSize(0)));
        getAs(daveS, "/api/v1/resources?organizationId=" + orgA).andExpect(status().isForbidden());
    }

    @Test
    void aDeactivatedManagerKeepsTheAssignmentRowButLosesEveryPrivilege() throws Exception {
        patchAs(bobS, "/api/v1/resources/" + a1, "{\"capacity\":21}").andExpect(status().isOk());

        setMembership(orgA, bob, Role.RESOURCE_MANAGER, MembershipStatus.INACTIVE);

        patchAs(bobS, "/api/v1/resources/" + a1, "{\"capacity\":22}").andExpect(status().isForbidden());
        getAs(bobS, "/api/v1/resources/" + a1).andExpect(status().isForbidden());
        assertThat(assignmentRepository.existsByResourceIdAndUserId(a1, bob)).isTrue();
        getAs(aliceS, "/api/v1/resources/" + a1 + "/managers").andExpect(jsonPath("$[0].effective").value(false));

        setMembership(orgA, bob, Role.RESOURCE_MANAGER, MembershipStatus.ACTIVE);
        patchAs(bobS, "/api/v1/resources/" + a1, "{\"capacity\":23}").andExpect(status().isOk());
    }

    @Test
    void aManagerDemotedToUserLosesTheirAssignmentPrivileges() throws Exception {
        setMembership(orgA, bob, Role.USER, MembershipStatus.ACTIVE);

        patchAs(bobS, "/api/v1/resources/" + a1, "{\"capacity\":22}").andExpect(status().isForbidden());
        getAs(bobS, "/api/v1/resources/" + a1).andExpect(status().isOk()).andExpect(jsonPath("$.canManage").value(false));
    }

    @Test
    void membersOfASuspendedOrganizationLoseAccessIncludingAdministrators() throws Exception {
        jdbc.update("update organizations set status = 'SUSPENDED' where id = ?", orgA);

        getAs(aliceS, "/api/v1/resources/" + a1).andExpect(status().isForbidden());
        patchAs(aliceS, "/api/v1/resources/" + a1, "{\"capacity\":5}").andExpect(status().isForbidden());
        getAs(daveS, "/api/v1/resources").andExpect(jsonPath("$.content", hasSize(0)));
    }

    // ---- 5. manipulating ids -------------------------------------------------------------------------

    @Test
    void mixingOrganizationAndResourceIdsNeverCrossesTheTenantBoundary() throws Exception {
        UUID maintenanceB = addMaintenance(b1, "2026-06-10T10:00:00Z", "2026-06-10T11:00:00Z", "Private");

        // A maintenance id of B's resource, addressed through A's own resource: scoped lookup finds nothing.
        deleteAs(aliceS, "/api/v1/resources/" + a1 + "/maintenance/" + maintenanceB).andExpect(status().isNotFound());
        patchAs(aliceS, "/api/v1/resources/" + a1 + "/maintenance/" + maintenanceB, json("reason", "x")).andExpect(status().isNotFound());
        assertThat(maintenanceRepository.findById(maintenanceB).orElseThrow().isCancelled()).isFalse();

        // The organization filter and the "assigned resources" view are bound to the caller's own memberships.
        getAs(aliceS, "/api/v1/resources?organizationId=" + orgB).andExpect(status().isForbidden());
        getAs(aliceS, "/api/v1/resources").andExpect(jsonPath("$.content[*].name", contains("A1", "A2")));
        getAs(aliceS, "/api/v1/organizations/" + orgB + "/managers/" + eve + "/resources").andExpect(status().isForbidden());
        getAs(aliceS, "/api/v1/organizations/" + orgA + "/managers/" + eve + "/resources").andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));

        // An organization id in a body or a user id from another organization changes nothing.
        patchAs(aliceS, "/api/v1/resources/" + a1, "{\"organizationId\":\"" + orgB + "\"}").andExpect(status().isOk());
        assertThat(resourceRepository.findById(a1).orElseThrow().getOrganizationId()).isEqualTo(orgA);
        postAs(aliceS, "/api/v1/resources/" + a1 + "/managers", json("userId", eve.toString())).andExpect(status().isNotFound());
        assertThat(assignmentRepository.existsByResourceIdAndUserId(a1, eve)).isFalse();
    }

    @Test
    void theDatabaseItselfRefusesACrossOrganizationAssignment() {
        // Defence in depth: even a buggy service could not store an assignment that crosses organizations.
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> assignmentRepository
                .saveAndFlush(new ManagerAssignment(orgB, a1, bob, null))).isInstanceOf(Exception.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> assignmentRepository
                .saveAndFlush(new ManagerAssignment(orgA, a1, eve, null))).isInstanceOf(Exception.class);
        assertThat(assignmentRepository.count()).isEqualTo(2);
    }

    // ---- 6. managers cannot escalate -----------------------------------------------------------------

    @Test
    void aManagerCannotAssignThemselvesOrOthersAndCannotGrantThemselvesAdministratorRights() throws Exception {
        postAs(bobS, "/api/v1/resources/" + a1 + "/managers", json("userId", bob.toString())).andExpect(status().isForbidden());
        postAs(bobS, "/api/v1/resources/" + a1 + "/managers", json("userId", carol.toString())).andExpect(status().isForbidden());
        postAs(bobS, "/api/v1/resources/" + a2 + "/managers", json("userId", bob.toString())).andExpect(status().isForbidden());
        deleteAs(bobS, "/api/v1/resources/" + a1 + "/managers/" + bob).andExpect(status().isForbidden());
        getAs(bobS, "/api/v1/resources/" + a1 + "/managers/eligible").andExpect(status().isForbidden());

        patchAs(bobS, "/api/v1/organizations/" + orgA + "/members/" + bob + "/role", json("role", "ADMIN")).andExpect(status().isForbidden());
        postAs(bobS, "/api/v1/organizations/" + orgA + "/members", json("email", "dave@example.com", "role", "ADMIN")).andExpect(status().isForbidden());
        postAs(bobS, "/api/v1/organizations/" + orgA + "/resources", createBody("New", "Lab", 5, "UTC")).andExpect(status().isForbidden());

        assertThat(assignmentRepository.existsByResourceIdAndUserId(a2, bob)).isFalse();
        assertThat(assignmentRepository.existsByResourceIdAndUserId(a1, carol)).isFalse();
        assertThat(jdbc.queryForObject("select role from organization_members where user_id = ?", String.class, bob))
                .isEqualTo("RESOURCE_MANAGER");
    }

    // ---- 7. anonymous ----------------------------------------------------------------------------------

    @Test
    void everyResourceEndpointRequiresAuthentication() throws Exception {
        String r = "/api/v1/resources/" + a1;
        mvc.perform(post("/api/v1/organizations/" + orgA + "/resources").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(createBody("x", "x", 1, "UTC"))).andExpect(status().isUnauthorized());
        mvc.perform(patch(r).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isUnauthorized());
        mvc.perform(put(r + "/schedule").with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"days\":[]}")).andExpect(status().isUnauthorized());
        mvc.perform(get(r + "/schedule")).andExpect(status().isUnauthorized());
        mvc.perform(get(r + "/maintenance")).andExpect(status().isUnauthorized());
        mvc.perform(get(r + "/managers")).andExpect(status().isUnauthorized());
        mvc.perform(delete(r + "/managers/" + bob).with(csrf())).andExpect(status().isUnauthorized());
    }

    @Test
    void writesWithoutACsrfTokenAreRejected() throws Exception {
        mvc.perform(patch("/api/v1/resources/" + a1).session(aliceS).contentType(MediaType.APPLICATION_JSON)
                .content("{\"capacity\":5}")).andExpect(status().isForbidden());

        assertThat(resourceRepository.findById(a1).orElseThrow().getCapacity()).isEqualTo(20);
    }

    @Test
    void anAdministratorCanManageAllResourcesInTheirOwnOrganization() throws Exception {
        patchAs(aliceS, "/api/v1/resources/" + a1, "{\"capacity\":31}").andExpect(status().isOk());
        patchAs(aliceS, "/api/v1/resources/" + a2, "{\"capacity\":32}").andExpect(status().isOk());
        patchAs(aliceS, "/api/v1/resources/" + a2 + "/status", "{\"status\":\"INACTIVE\"}").andExpect(status().isOk());
        openDay(a1, DayOfWeek.MONDAY, "09:00", "10:00");
        postAs(aliceS, "/api/v1/resources/" + a1 + "/maintenance",
                json("start", "2026-07-01T10:00", "end", "2026-07-01T11:00", "reason", "x")).andExpect(status().isCreated());
        getAs(aliceS, "/api/v1/resources/" + a2 + "/managers").andExpect(status().isOk());
    }
}
