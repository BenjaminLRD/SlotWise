package com.slotwise.resource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.mock.web.MockHttpSession;

import com.slotwise.organization.MembershipStatus;
import com.slotwise.organization.Role;

class ManagerAssignmentIT extends ResourceIntegrationTest {

    private UUID alice, bob, carol, dave, eve;
    private UUID orgA, orgB, a1, a2;
    private MockHttpSession aliceS;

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
        aliceS = login("alice@example.com");
    }

    @Test
    void anAdministratorAssignsAnActiveResourceManager() throws Exception {
        postAs(aliceS, "/api/v1/resources/" + a1 + "/managers", json("userId", bob.toString()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.userId").value(bob.toString()))
                .andExpect(jsonPath("$.email").value("bob@example.com"))
                .andExpect(jsonPath("$.effective").value(true));

        getAs(aliceS, "/api/v1/resources/" + a1 + "/managers").andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1))).andExpect(jsonPath("$[0].fullName").value("User bob@example.com"));
        assertThat(jdbc.queryForObject("select assigned_by from resource_manager_assignments where user_id = ?", UUID.class, bob))
                .isEqualTo(alice);
    }

    @Test
    void aManagerCanManageSeveralResourcesAndAResourceCanHaveSeveralManagers() throws Exception {
        postAs(aliceS, "/api/v1/resources/" + a1 + "/managers", json("userId", bob.toString())).andExpect(status().isCreated());
        postAs(aliceS, "/api/v1/resources/" + a2 + "/managers", json("userId", bob.toString())).andExpect(status().isCreated());
        postAs(aliceS, "/api/v1/resources/" + a1 + "/managers", json("userId", carol.toString())).andExpect(status().isCreated());

        getAs(aliceS, "/api/v1/resources/" + a1 + "/managers").andExpect(jsonPath("$[*].userId", containsInAnyOrder(bob.toString(), carol.toString())));
        getAs(aliceS, "/api/v1/organizations/" + orgA + "/managers/" + bob + "/resources")
                .andExpect(jsonPath("$[*].name", contains("A1", "A2")));
        getAs(aliceS, "/api/v1/organizations/" + orgA + "/managers/" + carol + "/resources")
                .andExpect(jsonPath("$[*].name", contains("A1")));
    }

    @Test
    void assigningTheSameManagerTwiceIsRejected() throws Exception {
        postAs(aliceS, "/api/v1/resources/" + a1 + "/managers", json("userId", bob.toString())).andExpect(status().isCreated());

        postAs(aliceS, "/api/v1/resources/" + a1 + "/managers", json("userId", bob.toString())).andExpect(status().isConflict());

        assertThat(jdbc.queryForObject("select count(*) from resource_manager_assignments", Integer.class)).isEqualTo(1);
    }

    @Test
    void theDatabaseRejectsDuplicateAssignmentsEvenWithoutTheServiceCheck() {
        assign(orgA, a1, bob);

        assertThatThrownBy(() -> assign(orgA, a1, bob)).isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uq_resource_manager_assignments");
    }

    @Test
    void onlyActiveResourceManagersCanBeAssigned() throws Exception {
        String url = "/api/v1/resources/" + a1 + "/managers";

        postAs(aliceS, url, json("userId", dave.toString())).andExpect(status().isUnprocessableEntity());   // USER
        postAs(aliceS, url, json("userId", alice.toString())).andExpect(status().isUnprocessableEntity());  // ADMIN
        setMembership(orgA, carol, Role.RESOURCE_MANAGER, MembershipStatus.INACTIVE);
        postAs(aliceS, url, json("userId", carol.toString())).andExpect(status().isUnprocessableEntity());  // inactive
        postAs(aliceS, url, json("userId", UUID.randomUUID().toString())).andExpect(status().isNotFound()); // unknown
        postAs(aliceS, url, json("userId", eve.toString())).andExpect(status().isNotFound());               // other org
        postAs(aliceS, url, "{}").andExpect(status().isBadRequest());

        assertThat(assignmentRepository.count()).isZero();
    }

    @Test
    void assignmentsCanBeRemovedAndRemovalOfAMissingOneIsNotFound() throws Exception {
        assign(orgA, a1, bob);

        deleteAs(aliceS, "/api/v1/resources/" + a1 + "/managers/" + bob).andExpect(status().isNoContent());
        deleteAs(aliceS, "/api/v1/resources/" + a1 + "/managers/" + bob).andExpect(status().isNotFound());

        assertThat(assignmentRepository.count()).isZero();
    }

    @Test
    void aRemovedManagerImmediatelyLosesAccess() throws Exception {
        assign(orgA, a1, bob);
        MockHttpSession bobS = login("bob@example.com");
        patchAs(bobS, "/api/v1/resources/" + a1, "{\"capacity\":30}").andExpect(status().isOk());

        deleteAs(aliceS, "/api/v1/resources/" + a1 + "/managers/" + bob).andExpect(status().isNoContent());

        patchAs(bobS, "/api/v1/resources/" + a1, "{\"capacity\":31}").andExpect(status().isForbidden());
    }

    @Test
    void eligibleManagersExcludeAssignedUsersAndEveryoneWhoCannotBeAssigned() throws Exception {
        assign(orgA, a1, bob);
        setMembership(orgA, dave, Role.USER, MembershipStatus.ACTIVE);

        getAs(aliceS, "/api/v1/resources/" + a1 + "/managers/eligible").andExpect(status().isOk())
                .andExpect(jsonPath("$.content[*].userId", contains(carol.toString())));
        getAs(aliceS, "/api/v1/resources/" + a2 + "/managers/eligible")
                .andExpect(jsonPath("$.content[*].userId", containsInAnyOrder(bob.toString(), carol.toString())));
    }

    @Test
    void removingAMemberFromTheOrganizationRemovesTheirAssignments() throws Exception {
        assign(orgA, a1, bob);
        assign(orgA, a2, bob);

        deleteAs(aliceS, "/api/v1/organizations/" + orgA + "/members/" + bob).andExpect(status().isNoContent());

        assertThat(assignmentRepository.count()).isZero();
    }

    @Test
    void theAssignedResourcesViewIsAdministratorOnly() throws Exception {
        assign(orgA, a1, bob);
        MockHttpSession bobS = login("bob@example.com");

        getAs(bobS, "/api/v1/organizations/" + orgA + "/managers/" + bob + "/resources").andExpect(status().isForbidden());
        getAs(aliceS, "/api/v1/organizations/" + orgA + "/managers/" + bob + "/resources").andExpect(status().isOk());
    }

    @Test
    void theDatabaseKeepsAssignmentsInsideOneOrganization() {
        UUID b1 = createResource(orgB, "B1");

        // resource of B with organization A, and a user who is not a member of the stated organization
        assertThatThrownBy(() -> jdbc.update("insert into resource_manager_assignments (organization_id, resource_id, user_id) values (?, ?, ?)",
                orgA, b1, bob)).isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("fk_assignments_resource");
        assertThatThrownBy(() -> jdbc.update("insert into resource_manager_assignments (organization_id, resource_id, user_id) values (?, ?, ?)",
                orgA, a1, eve)).isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("fk_assignments_member");
    }
}
