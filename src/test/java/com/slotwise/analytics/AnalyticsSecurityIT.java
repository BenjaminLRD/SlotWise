package com.slotwise.analytics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;

import com.slotwise.organization.MembershipStatus;
import com.slotwise.organization.Role;

/**
 * Who may read which analytics. Two organizations with data; a member, an assigned manager, an unassigned manager,
 * and administrators of both. Every endpoint (JSON and CSV) is exercised against every role.
 */
class AnalyticsSecurityIT extends AnalyticsIntegrationTest {

    private static final String Q = "?" + MARCH_WEEK;

    private UUID labA;
    private UUID roomA;
    private UUID orgB;
    private UUID labB;
    private UUID adminB;
    private UUID managerId;
    private UUID bystanderManagerId;
    private MockHttpSession adminBSession;
    private MockHttpSession member;
    private MockHttpSession manager;
    private MockHttpSession bystander;
    private MockHttpSession outsider;

    @BeforeEach
    void world() throws Exception {
        labA = resource(orgA, "Lab A", "Lab", "UTC", "08:00", "18:00");
        roomA = resource(orgA, "Room A", "Room", "UTC", "08:00", "18:00");
        confirmed(labA, "2030-03-04T09:00:00Z", "2030-03-04T11:00:00Z");
        confirmed(roomA, "2030-03-04T09:00:00Z", "2030-03-04T10:00:00Z");
        confirmed(roomA, "2030-03-05T09:00:00Z", "2030-03-05T10:00:00Z");

        adminB = registerUser("admin-b@an.test");
        orgB = createOrganization(adminB, "org-b");
        labB = resource(orgB, "Lab B", "Lab", "UTC", "08:00", "18:00");
        for (int i = 0; i < 5; i++) {
            confirmed(labB, "2030-03-0" + (4 + i) + "T09:00:00Z", "2030-03-0" + (4 + i) + "T10:00:00Z");
        }

        managerId = registerUser("manager@an.test");
        addMember(orgA, managerId, Role.RESOURCE_MANAGER);
        assign(orgA, labA, managerId);
        bystanderManagerId = registerUser("bystander@an.test");
        addMember(orgA, bystanderManagerId, Role.RESOURCE_MANAGER); // a manager with no assignment
        registerUser("outsider@an.test");

        adminBSession = login("admin-b@an.test");
        member = login("member-a@an.test");
        manager = login("manager@an.test");
        bystander = login("bystander@an.test");
        outsider = login("outsider@an.test");
    }

    private String org(UUID organization, String path) {
        return "/api/v1/organizations/" + organization + "/analytics/" + path + Q;
    }

    private String res(UUID resource, String path) {
        return "/api/v1/resources/" + resource + "/analytics/" + path + Q;
    }

    private static final List<String> ORG_PATHS = List.of("overview", "reservations", "utilization", "waitlists",
            "maintenance", "reservations.csv", "utilization.csv");
    private static final List<String> MANAGED_PATHS = List.of("managed/overview", "managed/reservations",
            "managed/utilization", "managed/waitlists", "managed/maintenance");
    private static final List<String> RESOURCE_PATHS = List.of("overview", "reservations", "utilization", "waitlists",
            "maintenance", "reservations.csv", "utilization.csv");

    // ---- organization reports: administrators only -------------------------------------------------------

    @Test
    void anAdministratorReadsOnlyTheirOwnOrganization() throws Exception {
        for (String path : ORG_PATHS) {
            getAs(admin, org(orgA, path)).andExpect(status().isOk());
            getAs(admin, org(orgB, path)).andExpect(status().isForbidden());
            getAs(adminBSession, org(orgA, path)).andExpect(status().isForbidden());
            getAs(adminBSession, org(orgB, path)).andExpect(status().isOk());
        }
    }

    @Test
    void theNumbersOfOneOrganizationNeverIncludeAnotherOnes() throws Exception {
        assertThat(num(body(admin, org(orgA, "reservations")), "$.summary.confirmed")).isEqualTo(3);
        assertThat(num(body(adminBSession, org(orgB, "reservations")), "$.summary.confirmed")).isEqualTo(5);
        String listed = body(admin, org(orgA, "utilization"));
        assertThat(listed).contains("Lab A", "Room A").doesNotContain("Lab B");
    }

    @Test
    void ordinaryMembersOutsidersAndAnonymousUsersAreRefusedEverywhere() throws Exception {
        for (String path : ORG_PATHS) {
            getAs(member, org(orgA, path)).andExpect(status().isForbidden());
            getAs(outsider, org(orgA, path)).andExpect(status().isForbidden());
            getAs(null, org(orgA, path)).andExpect(status().isUnauthorized());
        }
        for (String path : MANAGED_PATHS) {
            getAs(member, org(orgA, path)).andExpect(status().isForbidden());
            getAs(outsider, org(orgA, path)).andExpect(status().isForbidden());
            getAs(null, org(orgA, path)).andExpect(status().isUnauthorized());
        }
        for (String path : RESOURCE_PATHS) {
            getAs(member, res(labA, path)).andExpect(status().isForbidden());
            getAs(outsider, res(labA, path)).andExpect(status().isForbidden());
            getAs(null, res(labA, path)).andExpect(status().isUnauthorized());
        }
    }

    @Test
    void aManagerCannotReachOrganizationWideAnalyticsOrExports() throws Exception {
        for (String path : ORG_PATHS) {
            getAs(manager, org(orgA, path)).andExpect(status().isForbidden());
            getAs(manager, org(orgB, path)).andExpect(status().isForbidden());
        }
    }

    @Test
    void unknownOrganizationsAndResourcesLookLikeForeignOnes() throws Exception {
        getAs(admin, org(UUID.randomUUID(), "overview")).andExpect(status().isForbidden());
        getAs(admin, res(UUID.randomUUID(), "overview")).andExpect(status().isForbidden());
    }

    // ---- manipulated parameters --------------------------------------------------------------------------

    @Test
    void aForeignResourceIdInTheFilterIsRefusedNotAnsweredWithData() throws Exception {
        getAs(admin, org(orgA, "reservations") + "&resourceId=" + labB).andExpect(status().isNotFound());
        getAs(admin, org(orgA, "utilization") + "&resourceId=" + labB).andExpect(status().isNotFound());
        getAs(admin, org(orgA, "reservations.csv") + "&resourceId=" + labB).andExpect(status().isNotFound());
        getAs(admin, org(orgA, "overview") + "&resourceId=" + UUID.randomUUID()).andExpect(status().isNotFound());
    }

    @Test
    void extraParametersCannotSwitchTheTenant() throws Exception {
        String plain = body(admin, org(orgA, "reservations"));
        String tampered = body(admin, org(orgA, "reservations") + "&organizationId=" + orgB + "&org=" + orgB
                + "&scope=ORGANIZATION&resourceIds=" + labB + "&userId=" + adminB);
        assertThat(num(tampered, "$.summary.confirmed")).isEqualTo(num(plain, "$.summary.confirmed"));
        assertThat(tampered).doesNotContain("Lab B");
    }

    @Test
    void aSqlLookingCategoryIsJustAFilterValue() throws Exception {
        String json = body(admin, org(orgA, "reservations") + "&category=" + "x'%20OR%20'1'='1");
        assertThat(num(json, "$.summary.confirmed")).isZero();
        assertThat(rowCount("reservations")).isEqualTo(8);
    }

    // ---- managers: assigned resources only ---------------------------------------------------------------

    @Test
    void aManagerSeesOnlyTheirAssignedResourceInTheManagedReports() throws Exception {
        String json = body(manager, org(orgA, "managed/reservations"));
        assertThat(num(json, "$.summary.confirmed")).as("Lab A only").isEqualTo(1);
        assertThat(json).contains("Lab A").doesNotContain("Room A").doesNotContain("Lab B");

        String overview = body(manager, org(orgA, "managed/overview"));
        assertThat(value(overview, "$.scope")).isEqualTo("MANAGED_RESOURCES");
        assertThat(num(overview, "$.resources")).isEqualTo(1);
        assertThat(overview).doesNotContain("Room A");
        for (String path : MANAGED_PATHS) {
            String text = body(manager, org(orgA, path));
            assertThat(text).as(path).doesNotContain("Room A").doesNotContain("Lab B");
        }
    }

    @Test
    void aManagerCannotNameAResourceTheyDoNotManageInAFilter() throws Exception {
        getAs(manager, org(orgA, "managed/overview") + "&resourceId=" + roomA).andExpect(status().isNotFound());
        getAs(manager, org(orgA, "managed/overview") + "&resourceId=" + labB).andExpect(status().isNotFound());
        getAs(manager, org(orgA, "managed/overview") + "&resourceId=" + labA).andExpect(status().isOk());
    }

    @Test
    void aManagerReadsResourceAnalyticsOnlyForAssignedResources() throws Exception {
        for (String path : RESOURCE_PATHS) {
            getAs(manager, res(labA, path)).andExpect(status().isOk());
            getAs(manager, res(roomA, path)).andExpect(status().isForbidden());
            getAs(manager, res(labB, path)).andExpect(status().isForbidden());
            getAs(bystander, res(labA, path)).andExpect(status().isForbidden());
        }
    }

    @Test
    void aManagerWithoutAssignmentsGetsAnEmptyReportNeverTheOrganizations() throws Exception {
        String json = body(bystander, org(orgA, "managed/overview"));
        assertThat(num(json, "$.resources")).isZero();
        assertThat(num(json, "$.reservations.confirmed")).isZero();
        assertThat(json).doesNotContain("Lab A").doesNotContain("Room A");
    }

    @Test
    void anAssignmentInOneOrganizationGivesNothingInAnother() throws Exception {
        addMember(orgB, managerId, Role.RESOURCE_MANAGER); // manager of A's Lab A is also a (unassigned) manager of B
        String json = body(manager, org(orgB, "managed/overview"));
        assertThat(num(json, "$.resources")).isZero();
        assertThat(json).doesNotContain("Lab A").doesNotContain("Lab B");
        getAs(manager, org(orgB, "managed/overview") + "&resourceId=" + labB).andExpect(status().isNotFound());
    }

    @Test
    void administratorsSeeTheWholeOrganizationInTheManagedReports() throws Exception {
        String json = body(admin, org(orgA, "managed/overview"));
        assertThat(value(json, "$.scope")).isEqualTo("ORGANIZATION");
        assertThat(num(json, "$.resources")).isEqualTo(2);
    }

    @Test
    void demotedOrDeactivatedManagersLoseAccessImmediately() throws Exception {
        setMembership(orgA, managerId, Role.USER, MembershipStatus.ACTIVE); // demoted: the assignment row is inert
        getAs(manager, org(orgA, "managed/overview")).andExpect(status().isForbidden());
        getAs(manager, res(labA, "overview")).andExpect(status().isForbidden());

        setMembership(orgA, managerId, Role.RESOURCE_MANAGER, MembershipStatus.INACTIVE);
        getAs(manager, org(orgA, "managed/overview")).andExpect(status().isForbidden());
        getAs(manager, res(labA, "overview")).andExpect(status().isForbidden());
    }

    // ---- privacy -----------------------------------------------------------------------------------------

    @Test
    void noReportOrExportEverContainsPersonalData() throws Exception {
        for (String path : ORG_PATHS) {
            String text = body(admin, org(orgA, path));
            assertThat(text).as(path).doesNotContain("member-a", "admin-a", "@an.test").doesNotContain(memberA.toString())
                    .doesNotContain("userId").doesNotContain("User member");
        }
        for (String path : RESOURCE_PATHS) {
            String text = body(manager, res(labA, path));
            assertThat(text).as(path).doesNotContain("@an.test").doesNotContain(memberA.toString());
        }
    }

    // ---- validation (all 400) ----------------------------------------------------------------------------

    @Test
    void invalidInputIsRejectedWithClearErrors() throws Exception {
        String base = "/api/v1/organizations/" + orgA + "/analytics/overview";
        getAs(admin, base + "?period=CUSTOM&from=2030-01-01&to=2031-06-01").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(containsString("at most 366 days")));
        getAs(admin, base + "?period=CUSTOM&from=2030-03-10&to=2030-03-01").andExpect(status().isBadRequest());
        getAs(admin, base + "?period=CUSTOM&from=2030-03-10").andExpect(status().isBadRequest());
        getAs(admin, base + "?period=CUSTOM").andExpect(status().isBadRequest());
        getAs(admin, base + "?period=LAST_7_DAYS&from=2030-03-01&to=2030-03-02").andExpect(status().isBadRequest());
        getAs(admin, base + "?period=NEXT_CENTURY").andExpect(status().isBadRequest());
        getAs(admin, base + "?from=banana&to=2030-03-02").andExpect(status().isBadRequest());
        getAs(admin, base + "?period=TODAY&zone=Mars/Base").andExpect(status().isBadRequest());
        getAs(admin, base + "?resourceId=not-a-uuid").andExpect(status().isBadRequest());
        getAs(admin, base + "?category=" + "x".repeat(60)).andExpect(status().isBadRequest());
    }

    @Test
    void theLongestAllowedRangeStillWorks() throws Exception {
        getAs(admin, "/api/v1/organizations/" + orgA + "/analytics/overview?period=CUSTOM&from=2030-01-01&to=2030-12-31")
                .andExpect(status().isOk()).andExpect(jsonPath("$.period.days").value(365));
    }

    // ---- CSRF: analytics is GET-only ----------------------------------------------------------------------

    @Test
    void analyticsEndpointsAcceptNoStateChangingMethods() throws Exception {
        mvc.perform(post(org(orgA, "overview")).session(admin)
                .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf()))
                .andExpect(status().isMethodNotAllowed());
        mvc.perform(post(org(orgA, "overview")).session(admin)).andExpect(status().isForbidden()); // no CSRF token
    }

    // ---- CSV obeys the same rules -----------------------------------------------------------------------

    @Test
    void csvIsScopedAndRestrictedLikeTheJsonReports() throws Exception {
        String csv = body(admin, org(orgA, "reservations.csv"));
        assertThat(csv).contains("Lab A", "Room A").doesNotContain("Lab B");
        assertThat(csv.lines().count()).as("header + 3 reservations").isEqualTo(4);

        String managerCsv = body(manager, res(labA, "reservations.csv"));
        assertThat(managerCsv).contains("Lab A").doesNotContain("Room A");
        getAs(manager, res(roomA, "reservations.csv")).andExpect(status().isForbidden()).andExpect(content().string(not(containsString("Room A,"))));
    }
}
