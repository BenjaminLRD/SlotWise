package com.slotwise.web;

import static org.hamcrest.Matchers.anyOf;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;

import com.slotwise.analytics.AnalyticsIntegrationTest;
import com.slotwise.organization.Role;

/** The analytics dashboards in the browser: rendering, empty states, filters, scoping and permissions. */
class AnalyticsWebFlowIT extends AnalyticsIntegrationTest {

    private static final String WEEK = "?period=CUSTOM&from=2030-03-04&to=2030-03-10";

    private UUID lab;
    private UUID room;
    private MockHttpSession manager;
    private MockHttpSession bystander;
    private MockHttpSession member;

    @BeforeEach
    void world() throws Exception {
        lab = resource(orgA, "Computer Lab", "Lab", "UTC", "08:00", "18:00");
        room = resource(orgA, "Study Room", "Room", "UTC", "08:00", "18:00");
        confirmed(lab, "2030-03-04T09:00:00Z", "2030-03-04T11:00:00Z");
        confirmed(lab, "2030-03-05T09:00:00Z", "2030-03-05T10:00:00Z");
        cancelled(lab, "2030-03-06T09:00:00Z", "2030-03-06T10:00:00Z");
        confirmed(room, "2030-03-04T14:00:00Z", "2030-03-04T15:00:00Z");

        UUID managerId = registerUser("manager@an.test");
        addMember(orgA, managerId, Role.RESOURCE_MANAGER);
        assign(orgA, lab, managerId);
        addMember(orgA, registerUser("bystander@an.test"), Role.RESOURCE_MANAGER);
        manager = login("manager@an.test");
        bystander = login("bystander@an.test");
        member = login("member-a@an.test");
    }

    private org.springframework.test.web.servlet.ResultActions page(MockHttpSession session, String url) throws Exception {
        return mvc.perform(get(url).session(session));
    }

    @Test
    void theOrganizationDashboardShowsMetricsChartsTablesAndExports() throws Exception {
        page(admin, "/organizations/" + orgA + "/analytics" + WEEK).andExpect(status().isOk()).andExpect(view().name("analytics"))
                .andExpect(content().string(containsString("Cancellation rate")))
                .andExpect(content().string(anyOf(containsString("25.0 %"), containsString("25,0 %"))))
                .andExpect(content().string(containsString("sw-bars")))
                .andExpect(content().string(containsString("Utilization by resource")))
                .andExpect(content().string(containsString("Computer Lab")))
                .andExpect(content().string(containsString("Study Room")))
                .andExpect(content().string(containsString("Most used")))
                .andExpect(content().string(containsString("Peak usage by start hour")))
                .andExpect(content().string(containsString("Maintenance impact")))
                .andExpect(content().string(containsString("Waitlist")))
                .andExpect(content().string(containsString("reservations.csv?period=CUSTOM&amp;from=2030-03-04&amp;to=2030-03-10")))
                .andExpect(content().string(containsString("2030-03-04")));
    }

    @Test
    void chartsHaveTextAlternativesAndUnits() throws Exception {
        page(admin, "/organizations/" + orgA + "/analytics" + WEEK).andExpect(content().string(containsString("role=\"img\"")))
                .andExpect(content().string(containsString("aria-label=")))
                .andExpect(content().string(containsString("title=\"2030-03-04: 2 confirmed, 0 cancelled\"")))
                .andExpect(content().string(containsString("(count, by start date")))
                .andExpect(content().string(containsString("0 – 100 %")));
    }

    @Test
    void anEmptyPeriodShowsEmptyStatesInsteadOfMisleadingZeros() throws Exception {
        page(admin, "/organizations/" + orgA + "/analytics?period=CUSTOM&from=2031-01-01&to=2031-01-07").andExpect(status().isOk())
                .andExpect(content().string(containsString("No reservations in this period.")))
                .andExpect(content().string(containsString("n/a")))
                .andExpect(content().string(containsString("No maintenance in this period.")));
    }

    @Test
    void anOrganizationWithoutResourcesStillRenders() throws Exception {
        UUID other = registerUser("solo@an.test");
        UUID soloOrg = createOrganization(other, "solo-org");
        page(login("solo@an.test"), "/organizations/" + soloOrg + "/analytics").andExpect(status().isOk())
                .andExpect(content().string(containsString("No resources in scope.")));
    }

    @Test
    void anInvalidFilterShowsAMessageAboveTheDefaultReport() throws Exception {
        page(admin, "/organizations/" + orgA + "/analytics?period=CUSTOM&from=2020-01-01&to=2030-01-01").andExpect(status().isOk())
                .andExpect(content().string(containsString("at most 366 days")))
                .andExpect(content().string(containsString("Cancellation rate")));
        page(admin, "/organizations/" + orgA + "/analytics?period=BANANA").andExpect(status().isOk())
                .andExpect(content().string(containsString("Some filters were not understood")));
    }

    @Test
    void filtersAreAppliedAndKeptInTheForm() throws Exception {
        page(admin, "/organizations/" + orgA + "/analytics" + WEEK + "&category=Room").andExpect(status().isOk())
                .andExpect(content().string(containsString("value=\"Room\"")))
                .andExpect(content().string(not(containsString("<td>Computer Lab</td>"))));
    }

    @Test
    void thePageNeverShowsPersonalData() throws Exception {
        page(admin, "/organizations/" + orgA + "/analytics" + WEEK).andExpect(content().string(not(containsString("member-a@an.test"))))   // the booker of every fixture reservation
                .andExpect(content().string(not(containsString("manager@an.test"))))
                .andExpect(content().string(not(containsString(memberA.toString()))));
    }

    @Test
    void aManagerSeesTheirManagedDashboardWithoutExportsAndWithoutOtherResources() throws Exception {
        page(manager, "/organizations/" + orgA + "/analytics/managed" + WEEK).andExpect(status().isOk())
                .andExpect(content().string(containsString("Analytics of the resources you manage")))
                .andExpect(content().string(containsString("Computer Lab")))
                .andExpect(content().string(not(containsString("Study Room"))))
                .andExpect(content().string(not(containsString("reservations.csv"))));
    }

    @Test
    void aManagerWithoutAssignmentsSeesAnExplanationNotTheOrganization() throws Exception {
        page(bystander, "/organizations/" + orgA + "/analytics/managed" + WEEK).andExpect(status().isOk())
                .andExpect(content().string(containsString("not assigned to any resource")))
                .andExpect(content().string(not(containsString("Computer Lab"))))
                .andExpect(content().string(not(containsString("Study Room"))));
    }

    @Test
    void theResourceDashboardHasTheAnalyticsTabAndItsOwnExports() throws Exception {
        page(manager, "/resources/" + lab + "/analytics" + WEEK).andExpect(status().isOk())
                .andExpect(content().string(containsString("Computer Lab: analytics")))
                .andExpect(content().string(containsString("/resources/" + lab + "/analytics\"")))
                .andExpect(content().string(containsString("/api/v1/resources/" + lab + "/analytics/utilization.csv")))
                .andExpect(content().string(not(containsString("Study Room"))));
        page(manager, "/resources/" + room + "/analytics" + WEEK).andExpect(status().isForbidden());
    }

    @Test
    void ordinaryMembersAndAnonymousUsersCannotOpenAnyAnalyticsPage() throws Exception {
        for (String url : new String[] { "/organizations/" + orgA + "/analytics", "/organizations/" + orgA + "/analytics/managed",
                "/resources/" + lab + "/analytics" }) {
            page(member, url).andExpect(status().isForbidden());
            mvc.perform(get(url)).andExpect(status().is3xxRedirection());
        }
        page(manager, "/organizations/" + orgA + "/analytics").andExpect(status().isForbidden());
    }

    @Test
    void theOrganizationPageLinksToAnalyticsOnlyForThoseWhoMayUseIt() throws Exception {
        page(admin, "/organizations/" + orgA).andExpect(content().string(containsString("/organizations/" + orgA + "/analytics\"")));
        page(manager, "/organizations/" + orgA).andExpect(content().string(containsString("/analytics/managed\"")))
                .andExpect(content().string(not(containsString("/organizations/" + orgA + "/analytics\""))));
        page(member, "/organizations/" + orgA).andExpect(content().string(not(containsString("/analytics"))));
    }
}
