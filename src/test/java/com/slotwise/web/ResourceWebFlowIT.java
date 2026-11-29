package com.slotwise.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

import java.time.DayOfWeek;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MvcResult;

import com.slotwise.organization.Role;
import com.slotwise.resource.ManagerAssignmentRepository;
import com.slotwise.resource.MaintenanceRepository;
import com.slotwise.resource.Resource;
import com.slotwise.resource.ResourceRepository;
import com.slotwise.resource.ScheduleEntry;
import com.slotwise.resource.ScheduleRepository;
import com.slotwise.resource.ManagerAssignment;
import com.slotwise.support.ApiIntegrationTest;

/** Browser workflows for resources: pages render, forms work, and the server (not the HTML) enforces permissions. */
class ResourceWebFlowIT extends ApiIntegrationTest {

    @Autowired
    private ResourceRepository resources;
    @Autowired
    private ManagerAssignmentRepository assignments;
    @Autowired
    private ScheduleRepository schedules;
    @Autowired
    private MaintenanceRepository maintenance;

    private UUID alice, bob, dave, orgA;
    private UUID lab;
    private MockHttpSession aliceS, bobS, daveS;

    @BeforeEach
    void fixtures() throws Exception {
        alice = registerUser("alice@example.com");
        bob = registerUser("bob@example.com");
        dave = registerUser("dave@example.com");
        orgA = createOrganization(alice, "org-a");
        addMember(orgA, bob, Role.RESOURCE_MANAGER);
        addMember(orgA, dave, Role.USER);
        lab = resources.saveAndFlush(new Resource(orgA, "Computer Lab 1", "Twenty seats", "Computer lab", "Building A", 20,
                "Europe/Berlin")).getId();
        schedules.saveAndFlush(new ScheduleEntry(lab, DayOfWeek.WEDNESDAY, java.time.LocalTime.of(9, 0), java.time.LocalTime.of(18, 0)));
        assignments.saveAndFlush(new ManagerAssignment(orgA, lab, bob, null));
        aliceS = login("alice@example.com");
        bobS = login("bob@example.com");
        daveS = login("dave@example.com");
    }

    @Test
    void theDashboardAndOrganizationPagesLinkToTheResources() throws Exception {
        mvc.perform(get("/dashboard").session(daveS)).andExpect(status().isOk())
                .andExpect(content().string(containsString("/organizations/" + orgA + "/resources")));
        mvc.perform(get("/organizations/" + orgA).session(daveS)).andExpect(status().isOk())
                .andExpect(content().string(containsString("/organizations/" + orgA + "/resources")));
    }

    @Test
    void discoveryListsResourcesWithFiltersAndShowsManagementControlsOnlyToAdministrators() throws Exception {
        mvc.perform(get("/organizations/" + orgA + "/resources").session(daveS)).andExpect(status().isOk())
                .andExpect(view().name("resources")).andExpect(content().string(containsString("Computer Lab 1")))
                .andExpect(content().string(containsString("Building A")))
                .andExpect(content().string(not(containsString("New resource"))));
        mvc.perform(get("/organizations/" + orgA + "/resources").session(aliceS))
                .andExpect(content().string(containsString("New resource")));
        mvc.perform(get("/organizations/" + orgA + "/resources?category=Study room").session(daveS))
                .andExpect(content().string(not(containsString("Computer Lab 1")))).andExpect(content().string(containsString("No resources match")));
        mvc.perform(get("/organizations/" + orgA + "/resources?minCapacity=21").session(daveS))
                .andExpect(content().string(containsString("No resources match")));
        mvc.perform(get("/organizations/" + orgA + "/resources?manageable=true").session(bobS))
                .andExpect(content().string(containsString("Computer Lab 1")));
        mvc.perform(get("/organizations/" + orgA + "/resources?manageable=true").session(daveS))
                .andExpect(content().string(containsString("No resources match")));
    }

    @Test
    void aStrangerGetsAForbiddenPageNotAnyResourceData() throws Exception {
        registerUser("mallory@example.com");
        MockHttpSession mallory = login("mallory@example.com");

        for (String url : new String[] { "/organizations/" + orgA + "/resources", "/resources/" + lab,
                "/resources/" + lab + "/availability", "/resources/" + lab + "/schedule", "/resources/" + lab + "/maintenance",
                "/resources/" + lab + "/managers", "/resources/" + lab + "/edit", "/organizations/" + orgA + "/resources/new" }) {
            mvc.perform(get(url).session(mallory)).andExpect(status().isForbidden())
                    .andExpect(content().string(not(containsString("Computer Lab 1"))));
        }
    }

    @Test
    void detailPageShowsOpeningHoursAndHidesManagementFromOrdinaryUsers() throws Exception {
        mvc.perform(get("/resources/" + lab).session(daveS)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Computer Lab 1")))
                .andExpect(content().string(containsString("09:00–18:00")))
                .andExpect(content().string(containsString("Europe/Berlin")))
                .andExpect(content().string(not(containsString("Edit details"))))
                .andExpect(content().string(not(containsString("/maintenance"))))
                .andExpect(content().string(not(containsString("/managers"))));
        mvc.perform(get("/resources/" + lab).session(bobS)).andExpect(content().string(containsString("Edit details")))
                .andExpect(content().string(containsString("/maintenance")));
    }

    @Test
    void administratorsCreateResourcesThroughTheForm() throws Exception {
        mvc.perform(get("/organizations/" + orgA + "/resources/new").session(aliceS)).andExpect(status().isOk())
                .andExpect(view().name("resource-form"));

        MvcResult created = mvc.perform(post("/organizations/" + orgA + "/resources").session(aliceS).with(csrf())
                .param("name", "Study Room 4").param("category", "Study room").param("capacity", "6")
                .param("timeZone", "Europe/Berlin").param("location", "Library")).andExpect(status().is3xxRedirection())
                .andExpect(flash().attributeExists("success")).andReturn();

        String location = created.getResponse().getRedirectedUrl();
        mvc.perform(get(location).session(aliceS)).andExpect(content().string(containsString("Study Room 4")));
        assertThat(jdbc.queryForObject("select organization_id from resources where name = 'Study Room 4'", UUID.class)).isEqualTo(orgA);
    }

    @Test
    void theCreateFormShowsValidationAndDuplicateNameErrorsAndIsAdminOnly() throws Exception {
        mvc.perform(post("/organizations/" + orgA + "/resources").session(aliceS).with(csrf()).param("name", "")
                .param("category", "x").param("capacity", "0").param("timeZone", "Mars/Phobos")).andExpect(status().isOk())
                .andExpect(view().name("resource-form")).andExpect(content().string(containsString("is-invalid")));
        mvc.perform(post("/organizations/" + orgA + "/resources").session(aliceS).with(csrf()).param("name", "computer lab 1")
                .param("category", "x").param("capacity", "5").param("timeZone", "UTC")).andExpect(status().isOk())
                .andExpect(content().string(containsString("already exists")));
        mvc.perform(post("/organizations/" + orgA + "/resources").session(daveS).with(csrf()).param("name", "Sneaky")
                .param("category", "x").param("capacity", "5").param("timeZone", "UTC")).andExpect(status().isForbidden());
        mvc.perform(get("/organizations/" + orgA + "/resources/new").session(bobS)).andExpect(status().isForbidden());

        assertThat(jdbc.queryForObject("select count(*) from resources", Integer.class)).isEqualTo(1);
    }

    @Test
    void assignedManagersEditTheirResourceButOthersCannot() throws Exception {
        mvc.perform(get("/resources/" + lab + "/edit").session(bobS)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Computer Lab 1")));
        mvc.perform(post("/resources/" + lab).session(bobS).with(csrf()).param("name", "Computer Lab One").param("category", "Computer lab")
                .param("capacity", "24").param("timeZone", "Europe/Berlin")).andExpect(redirectedUrl("/resources/" + lab));
        mvc.perform(post("/resources/" + lab).session(daveS).with(csrf()).param("name", "Hacked").param("category", "x")
                .param("capacity", "1").param("timeZone", "UTC")).andExpect(status().isForbidden());
        mvc.perform(get("/resources/" + lab + "/edit").session(daveS)).andExpect(status().isForbidden());

        assertThat(jdbc.queryForObject("select name || '/' || capacity from resources where id = ?", String.class, lab))
                .isEqualTo("Computer Lab One/24");
    }

    @Test
    void managersCannotDeactivateThroughTheStatusForm() throws Exception {
        mvc.perform(post("/resources/" + lab + "/status").session(bobS).with(csrf()).param("status", "INACTIVE"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/resources/" + lab + "/status").session(bobS).with(csrf()).param("status", "UNDER_MAINTENANCE"))
                .andExpect(flash().attributeExists("success"));
        mvc.perform(post("/resources/" + lab + "/status").session(aliceS).with(csrf()).param("status", "INACTIVE"))
                .andExpect(flash().attributeExists("success"));

        assertThat(jdbc.queryForObject("select status from resources where id = ?", String.class, lab)).isEqualTo("INACTIVE");
        mvc.perform(get("/resources/" + lab).session(daveS)).andExpect(status().isNotFound());
    }

    @Test
    void theAvailabilityPageShowsOpeningHoursMaintenanceAndFreeTime() throws Exception {
        // 2026-06-10 is a Wednesday; Berlin is UTC+2, so 10:00Z-11:30Z is 12:00-13:30 local.
        jdbc.update("insert into resource_maintenance (resource_id, starts_at, ends_at, reason) values (?, '2026-06-10T10:00:00Z', '2026-06-10T11:30:00Z', 'Secret reason')", lab);

        mvc.perform(get("/resources/" + lab + "/availability?date=2026-06-10").session(daveS)).andExpect(status().isOk())
                .andExpect(content().string(containsString("09:00 – 12:00")))
                .andExpect(content().string(containsString("13:30 – 18:00")))
                .andExpect(content().string(containsString("Europe/Berlin")))
                .andExpect(content().string(not(containsString("Secret reason"))));
        mvc.perform(get("/resources/" + lab + "/availability?date=2026-06-10").session(aliceS))
                .andExpect(content().string(containsString("Secret reason")));
        mvc.perform(get("/resources/" + lab + "/availability?date=2026-06-09").session(daveS))
                .andExpect(content().string(containsString("Closed on this day.")));
        mvc.perform(get("/resources/" + lab + "/availability?date=nonsense").session(daveS)).andExpect(status().isBadRequest());
    }

    @Test
    void theScheduleFormSavesParsesAndReportsErrors() throws Exception {
        mvc.perform(get("/resources/" + lab + "/schedule").session(bobS)).andExpect(status().isOk())
                .andExpect(content().string(containsString("09:00-18:00")));

        mvc.perform(post("/resources/" + lab + "/schedule").session(bobS).with(csrf()).param("hours[0]", "09:00-12:00, 13:00-18:00")
                .param("hours[1]", "").param("hours[2]", "closed").param("hours[3]", "").param("hours[4]", "")
                .param("hours[5]", "10:00-14:00").param("hours[6]", ""))
                .andExpect(redirectedUrl("/resources/" + lab + "/schedule")).andExpect(flash().attributeExists("success"));
        assertThat(jdbc.queryForObject("select count(*) from resource_schedules where resource_id = ?", Integer.class, lab)).isEqualTo(3);

        mvc.perform(post("/resources/" + lab + "/schedule").session(bobS).with(csrf()).param("hours[0]", "09:00-13:00, 12:00-18:00"))
                .andExpect(status().isOk()).andExpect(content().string(containsString("overlap")))
                .andExpect(content().string(containsString("09:00-13:00, 12:00-18:00")));
        mvc.perform(post("/resources/" + lab + "/schedule").session(bobS).with(csrf()).param("hours[0]", "nine to five"))
                .andExpect(status().isOk()).andExpect(content().string(containsString("not a valid interval")));
        mvc.perform(post("/resources/" + lab + "/schedule").session(daveS).with(csrf()).param("hours[0]", "09:00-18:00"))
                .andExpect(status().isForbidden());

        assertThat(jdbc.queryForObject("select count(*) from resource_schedules where resource_id = ?", Integer.class, lab)).isEqualTo(3);
    }

    @Test
    void theMaintenancePageCreatesRejectsOverlapsAndCancels() throws Exception {
        String url = "/resources/" + lab + "/maintenance";
        mvc.perform(post(url).session(bobS).with(csrf()).param("start", "2026-06-10T12:00").param("end", "2026-06-10T13:30")
                .param("reason", "Projector")).andExpect(redirectedUrl(url)).andExpect(flash().attributeExists("success"));
        mvc.perform(get(url).session(bobS)).andExpect(status().isOk()).andExpect(content().string(containsString("Projector")))
                .andExpect(content().string(containsString("2026-06-10 12:00")));

        mvc.perform(post(url).session(bobS).with(csrf()).param("start", "2026-06-10T13:00").param("end", "2026-06-10T14:00")
                .param("reason", "Clash")).andExpect(status().isOk()).andExpect(content().string(containsString("overlaps")));
        mvc.perform(post(url).session(bobS).with(csrf()).param("start", "2026-06-10T15:00").param("end", "2026-06-10T14:00")
                .param("reason", "Backwards")).andExpect(status().isOk()).andExpect(content().string(containsString("after its start")));
        mvc.perform(post(url).session(daveS).with(csrf()).param("start", "2026-06-11T12:00").param("end", "2026-06-11T13:00")
                .param("reason", "x")).andExpect(status().isForbidden());
        assertThat(jdbc.queryForObject("select count(*) from resource_maintenance", Integer.class)).isEqualTo(1);

        UUID id = jdbc.queryForObject("select id from resource_maintenance", UUID.class);
        mvc.perform(post(url + "/" + id).session(bobS).with(csrf()).param("start", "2026-06-10T12:00").param("end", "2026-06-10T14:00")
                .param("reason", "Longer")).andExpect(flash().attributeExists("success"));
        mvc.perform(post(url + "/" + id + "/cancel").session(bobS).with(csrf())).andExpect(flash().attributeExists("success"));
        assertThat(maintenance.findById(id).orElseThrow().isCancelled()).isTrue();
    }

    @Test
    void theManagersPageLetsAdministratorsAssignAndRemoveAndShowsManagersTheirColleagues() throws Exception {
        UUID carol = registerUser("carol@example.com");
        addMember(orgA, carol, Role.RESOURCE_MANAGER);
        String url = "/resources/" + lab + "/managers";

        mvc.perform(get(url).session(aliceS)).andExpect(status().isOk()).andExpect(content().string(containsString("carol@example.com")))
                .andExpect(content().string(containsString("bob@example.com")));
        mvc.perform(post(url).session(aliceS).with(csrf()).param("userId", carol.toString()))
                .andExpect(redirectedUrl(url)).andExpect(flash().attributeExists("success"));
        mvc.perform(post(url).session(aliceS).with(csrf()).param("userId", carol.toString()))
                .andExpect(flash().attributeExists("error")); // duplicate
        mvc.perform(post(url).session(aliceS).with(csrf()).param("userId", dave.toString()))
                .andExpect(flash().attributeExists("error")); // plain user
        assertThat(assignments.existsByResourceIdAndUserId(lab, carol)).isTrue();

        // A manager may look at the page but cannot change anything.
        mvc.perform(get(url).session(bobS)).andExpect(status().isOk()).andExpect(content().string(not(containsString("Assign a manager"))));
        mvc.perform(post(url).session(bobS).with(csrf()).param("userId", bob.toString())).andExpect(status().isForbidden());
        mvc.perform(post(url + "/" + carol + "/remove").session(bobS).with(csrf())).andExpect(status().isForbidden());
        mvc.perform(get(url).session(daveS)).andExpect(status().isForbidden());

        mvc.perform(post(url + "/" + carol + "/remove").session(aliceS).with(csrf())).andExpect(flash().attributeExists("success"));
        assertThat(assignments.existsByResourceIdAndUserId(lab, carol)).isFalse();
    }

    @Test
    void postsWithoutACsrfTokenAreRejected() throws Exception {
        mvc.perform(post("/resources/" + lab).session(aliceS).param("name", "X").param("category", "x").param("capacity", "5")
                .param("timeZone", "UTC")).andExpect(status().isForbidden());
        mvc.perform(post("/resources/" + lab + "/schedule").session(aliceS).param("hours[0]", "09:00-10:00")).andExpect(status().isForbidden());
    }
}
