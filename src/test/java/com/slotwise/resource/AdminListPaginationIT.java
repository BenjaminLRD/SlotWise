package com.slotwise.resource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;

import com.jayway.jsonpath.JsonPath;
import com.slotwise.organization.Role;
import com.slotwise.reservation.ReservationIntegrationTest;

/**
 * Administrator and manager lists are paged in the database query (never loaded whole and sliced in memory): bounded
 * page size, a deterministic order that never skips or repeats a row across pages, and tenant scoping inside the query.
 */
class AdminListPaginationIT extends ReservationIntegrationTest {

    private UUID orgA;
    private UUID orgB;
    private UUID lab;
    private UUID labB;
    private MockHttpSession admin;
    private MockHttpSession adminB;
    private final Set<UUID> membersOfA = new HashSet<>();
    private final Set<UUID> membersOfB = new HashSet<>();

    @BeforeEach
    void fixtures() throws Exception {
        UUID adminId = registerUser("admin@example.com");
        orgA = createOrganization(adminId, "org-a");
        membersOfA.add(adminId);
        UUID adminBId = registerUser("admin-b@example.com");
        orgB = createOrganization(adminBId, "org-b");
        membersOfB.add(adminBId);
        lab = createResource(orgA, "Lab A");
        labB = createResource(orgB, "Lab B");
        admin = login("admin@example.com");
        adminB = login("admin-b@example.com");
    }

    private void addMembers(UUID org, Set<UUID> into, String prefix, int count, Role role) {
        for (int i = 0; i < count; i++) {
            UUID id = registerUser(prefix + i + "@example.com");
            addMember(org, id, role);
            into.add(id);
        }
    }

    private static List<String> ids(String json, String path) {
        return JsonPath.read(json, path);
    }

    private String readAs(MockHttpSession as, String url) throws Exception {
        return getAs(as, url).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    // ---- members -----------------------------------------------------------------------------------------

    @Test
    void membersArePagedWithADefaultSizeAndADeterministicOrderThatNeverRepeatsOrSkips() throws Exception {
        addMembers(orgA, membersOfA, "a-member", 44, Role.USER);                  // 45 members with the administrator
        addMembers(orgB, membersOfB, "b-member", 30, Role.USER);

        String first = readAs(admin, "/api/v1/organizations/" + orgA + "/members");
        assertThat(ids(first, "$.content")).as("default page size").hasSize(20);
        assertThat((int) JsonPath.read(first, "$.totalElements")).isEqualTo(45);
        assertThat((int) JsonPath.read(first, "$.totalPages")).isEqualTo(3);

        List<String> everyone = new ArrayList<>();
        for (int page = 0; page < 3; page++) {
            everyone.addAll(ids(readAs(admin, "/api/v1/organizations/" + orgA + "/members?page=" + page), "$.content[*].userId"));
        }
        assertThat(everyone).as("every member exactly once across the pages").hasSize(45).doesNotHaveDuplicates();
        assertThat(everyone.stream().map(UUID::fromString).toList()).containsExactlyInAnyOrderElementsOf(membersOfA);
        assertThat(everyone).as("nobody from the other organization").noneMatch(id -> membersOfB.contains(UUID.fromString(id)));

        // the same request twice gives the same order
        assertThat(ids(readAs(admin, "/api/v1/organizations/" + orgA + "/members?page=1&size=10"), "$.content[*].userId"))
                .isEqualTo(ids(readAs(admin, "/api/v1/organizations/" + orgA + "/members?page=1&size=10"), "$.content[*].userId"));
    }

    @Test
    void thePageSizeIsClampedToOneHundredAndOddParametersAreHarmless() throws Exception {
        addMembers(orgA, membersOfA, "a-member", 120, Role.USER);

        String big = readAs(admin, "/api/v1/organizations/" + orgA + "/members?size=100000");
        assertThat(ids(big, "$.content")).as("a client cannot ask for everything at once").hasSize(100);
        assertThat((int) JsonPath.read(big, "$.size")).isEqualTo(100);
        assertThat(ids(readAs(admin, "/api/v1/organizations/" + orgA + "/members?size=0"), "$.content")).hasSize(1);
        assertThat(ids(readAs(admin, "/api/v1/organizations/" + orgA + "/members?page=-3&size=5"), "$.content")).hasSize(5);
        assertThat(ids(readAs(admin, "/api/v1/organizations/" + orgA + "/members?page=9999"), "$.content")).as("beyond the end").isEmpty();
        getAs(admin, "/api/v1/organizations/" + orgA + "/members?page=abc").andExpect(status().isBadRequest());
    }

    @Test
    void anotherOrganizationsAdministratorSeesOnlyTheirOwnMembersAndCannotReadOurs() throws Exception {
        addMembers(orgA, membersOfA, "a-member", 25, Role.USER);
        addMembers(orgB, membersOfB, "b-member", 3, Role.USER);

        String theirs = readAs(adminB, "/api/v1/organizations/" + orgB + "/members");
        assertThat((int) JsonPath.read(theirs, "$.totalElements")).isEqualTo(4);
        assertThat(ids(theirs, "$.content[*].userId").stream().map(UUID::fromString)).containsExactlyInAnyOrderElementsOf(membersOfB);
        getAs(adminB, "/api/v1/organizations/" + orgA + "/members?size=100").andExpect(status().isForbidden());
    }

    @Test
    void theMembersPageShowsOneBoundedPageWithNavigationAndKeepsThePageAfterAnAction() throws Exception {
        addMembers(orgA, membersOfA, "a-member", 44, Role.USER);
        String url = "/organizations/" + orgA + "/members";

        mvc.perform(get(url).session(admin)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Showing 1–20 of 45 members")))
                .andExpect(content().string(containsString("rel=\"next\"")))
                .andExpect(content().string(containsString(url + "?page=1")));
        String last = mvc.perform(get(url).param("page", "2").session(admin)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Showing 41–45 of 45 members")))
                .andExpect(content().string(containsString("aria-disabled=\"true\""))).andReturn().getResponse().getContentAsString();
        assertThat(last.split("<tr>", -1).length - 1).as("one table row per member on the last page, plus the header").isLessThanOrEqualTo(6);

        UUID someone = membersOfA.stream().filter(id -> !id.equals(membersOfA.iterator().next())).findFirst().orElseThrow();
        mvc.perform(post(url + "/" + someone + "/role").param("role", "RESOURCE_MANAGER").param("page", "2").session(admin).with(csrf()))
                .andExpect(status().is3xxRedirection()).andExpect(header().string("Location", url + "?page=2"));
    }

    // ---- maintenance history ---------------------------------------------------------------------------------

    private void addPeriods(UUID resource, int count) {
        for (int i = 0; i < count; i++) {   // one hour each, one a day, so none overlap; dates in the future and the past
            addMaintenance(resource, java.time.Instant.parse("2040-01-01T10:00:00Z").plus(java.time.Duration.ofDays(i)).toString(),
                    java.time.Instant.parse("2040-01-01T11:00:00Z").plus(java.time.Duration.ofDays(i)).toString(), "Job " + i);
        }
    }

    @Test
    void maintenanceIsPagedNewestFirstWithAStableOrderAndTenantScoping() throws Exception {
        addPeriods(lab, 45);
        addPeriods(labB, 7);
        String url = "/api/v1/resources/" + lab + "/maintenance";

        String first = readAs(admin, url);
        assertThat(ids(first, "$.content")).hasSize(20);
        assertThat((int) JsonPath.read(first, "$.totalElements")).isEqualTo(45);
        assertThat((String) JsonPath.read(first, "$.content[0].reason")).as("newest first").isEqualTo("Job 44");

        List<String> reasons = new ArrayList<>();
        for (int page = 0; page < 3; page++) {
            reasons.addAll(ids(readAs(admin, url + "?page=" + page), "$.content[*].reason"));
        }
        assertThat(reasons).hasSize(45).doesNotHaveDuplicates();
        assertThat(ids(readAs(admin, url + "?size=5000"), "$.content")).hasSize(45 > 100 ? 100 : 45);

        // the other organization's resource is not reachable, and its periods are not in ours
        getAs(admin, "/api/v1/resources/" + labB + "/maintenance").andExpect(status().isForbidden());
        assertThat(reasons).as("no leak from the other resource").doesNotContain("Job 45");
        assertThat((int) JsonPath.read(readAs(adminB, "/api/v1/resources/" + labB + "/maintenance"), "$.totalElements")).isEqualTo(7);
    }

    @Test
    void cancelledPeriodsAreHiddenUnlessAskedForAndCountedInTheTotal() throws Exception {
        addPeriods(lab, 25);
        jdbc.update("update resource_maintenance set cancelled_at = now() where resource_id = ? and reason in ('Job 0','Job 1','Job 2')", lab);
        String url = "/api/v1/resources/" + lab + "/maintenance";

        assertThat((int) JsonPath.read(readAs(admin, url), "$.totalElements")).isEqualTo(22);
        assertThat((int) JsonPath.read(readAs(admin, url + "?includeCancelled=true"), "$.totalElements")).isEqualTo(25);
    }

    @Test
    void theMaintenancePageIsBoundedAndKeepsItsFilterWhenPaging() throws Exception {
        addPeriods(lab, 35);
        String url = "/resources/" + lab + "/maintenance";

        mvc.perform(get(url).session(admin)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Showing 1–15 of 35 maintenance periods")))
                .andExpect(content().string(containsString("includeCancelled=true&amp;page=1")))
                .andExpect(content().string(containsString("Hide cancelled periods")));
        mvc.perform(get(url).param("page", "2").param("includeCancelled", "false").session(admin)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Showing 31–35 of 35 maintenance periods")))
                .andExpect(content().string(containsString("Show cancelled periods")))
                .andExpect(content().string(not(containsString("Job 34"))));          // that one is on the first page (newest first)
    }

    @Test
    void anEmptyMaintenanceListSaysSo() throws Exception {
        mvc.perform(get("/resources/" + lab + "/maintenance").session(admin)).andExpect(status().isOk())
                .andExpect(content().string(containsString("No maintenance periods yet.")));
    }

    @Test
    void theResourceOverviewListsAtMostFiveUpcomingPeriodsAndNoPastOnes() throws Exception {
        addMaintenance(lab, "2020-01-01T10:00:00Z", "2020-01-01T11:00:00Z", "Ancient works");
        addPeriods(lab, 12);

        String page = mvc.perform(get("/resources/" + lab).session(admin)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(page).contains("Upcoming maintenance").contains("Job 0").contains("Job 4").doesNotContain("Job 5")
                .doesNotContain("Ancient works").contains("All maintenance");
    }

    // ---- eligible managers -----------------------------------------------------------------------------------

    @Test
    void eligibleManagersArePagedByNameAndLimitedOnThePage() throws Exception {
        addMembers(orgA, membersOfA, "mgr", 130, Role.RESOURCE_MANAGER);
        String url = "/api/v1/resources/" + lab + "/managers/eligible";

        String first = readAs(admin, url);
        assertThat(ids(first, "$.content")).hasSize(20);
        assertThat((int) JsonPath.read(first, "$.totalElements")).isEqualTo(130);
        assertThat(ids(readAs(admin, url + "?size=9999"), "$.content")).as("clamped").hasSize(100);

        mvc.perform(get("/resources/" + lab + "/managers").session(admin)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Showing the first")))
                .andExpect(content().string(containsString("of")))
                .andExpect(content().string(containsString("130")));
        assertThat(ids(readAs(admin, url + "?page=1&size=100"), "$.content")).hasSize(30);
    }
}
