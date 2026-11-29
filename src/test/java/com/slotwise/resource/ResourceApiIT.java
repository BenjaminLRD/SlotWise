package com.slotwise.resource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;

import com.slotwise.organization.Role;

class ResourceApiIT extends ResourceIntegrationTest {

    private UUID alice;
    private UUID dave;
    private UUID orgA;
    private MockHttpSession aliceSession;
    private MockHttpSession daveSession;

    @BeforeEach
    void fixtures() throws Exception {
        alice = registerUser("alice@example.com");
        dave = registerUser("dave@example.com");
        orgA = createOrganization(alice, "org-a");
        addMember(orgA, dave, Role.USER);
        aliceSession = login("alice@example.com");
        daveSession = login("dave@example.com");
    }

    @Test
    void administratorCreatesAResourceInTheirOrganization() throws Exception {
        postAs(aliceSession, "/api/v1/organizations/" + orgA + "/resources", createBody("Lab 1", "Computer lab", 30, "Europe/Berlin"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").exists())
                .andExpect(jsonPath("$.organizationId").value(orgA.toString()))
                .andExpect(jsonPath("$.name").value("Lab 1"))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.capacity").value(30))
                .andExpect(jsonPath("$.timeZone").value("Europe/Berlin"))
                .andExpect(jsonPath("$.canManage").value(true));

        assertThat(jdbc.queryForObject("select count(*) from resources where organization_id = ?", Integer.class, orgA))
                .isEqualTo(1);
    }

    @Test
    void creationIsValidatedWithFieldLevelErrors() throws Exception {
        String url = "/api/v1/organizations/" + orgA + "/resources";

        postAs(aliceSession, url, createBody("Lab", "Lab", 0, "UTC")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.capacity").exists());
        postAs(aliceSession, url, createBody("Lab", "Lab", 10, "Mars/Phobos")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.timeZone").exists());
        postAs(aliceSession, url, createBody("", "", 10, "UTC")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.name").exists()).andExpect(jsonPath("$.errors.category").exists());
        postAs(aliceSession, url, "{\"name\":\"Lab\",\"category\":\"Lab\",\"timeZone\":\"UTC\"}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors.capacity").exists());

        assertThat(jdbc.queryForObject("select count(*) from resources", Integer.class)).isZero();
    }

    @Test
    void namesAreUniquePerOrganizationIgnoringCaseButNotAcrossOrganizations() throws Exception {
        UUID erin = registerUser("erin@example.com");
        UUID orgB = createOrganization(erin, "org-b");
        MockHttpSession erinSession = login("erin@example.com");
        postAs(aliceSession, "/api/v1/organizations/" + orgA + "/resources", createBody("Lab 1", "Lab", 5, "UTC"))
                .andExpect(status().isCreated());

        postAs(aliceSession, "/api/v1/organizations/" + orgA + "/resources", createBody("  LAB 1 ", "Lab", 5, "UTC"))
                .andExpect(status().isConflict());
        postAs(erinSession, "/api/v1/organizations/" + orgB + "/resources", createBody("Lab 1", "Lab", 5, "UTC"))
                .andExpect(status().isCreated());
    }

    @Test
    void creationIgnoresAnOrganizationIdInTheBody() throws Exception {
        UUID erin = registerUser("erin@example.com");
        UUID orgB = createOrganization(erin, "org-b");

        postAs(aliceSession, "/api/v1/organizations/" + orgA + "/resources",
                "{\"name\":\"Lab\",\"category\":\"Lab\",\"capacity\":5,\"timeZone\":\"UTC\",\"organizationId\":\"" + orgB + "\"}")
                .andExpect(status().isCreated()).andExpect(jsonPath("$.organizationId").value(orgA.toString()));

        assertThat(jdbc.queryForObject("select count(*) from resources where organization_id = ?", Integer.class, orgB))
                .isZero();
    }

    @Test
    void categoriesAreNormalizedAndSuggested() throws Exception {
        String url = "/api/v1/organizations/" + orgA + "/resources";
        postAs(aliceSession, url, createBody("A", "  Study    room ", 4, "UTC")).andExpect(status().isCreated())
                .andExpect(jsonPath("$.category").value("Study room"));
        postAs(aliceSession, url, createBody("B", "Meeting room", 8, "UTC")).andExpect(status().isCreated());
        postAs(aliceSession, url, createBody("C", "Study room", 4, "UTC")).andExpect(status().isCreated());

        getAs(daveSession, "/api/v1/organizations/" + orgA + "/resource-categories").andExpect(status().isOk())
                .andExpect(jsonPath("$", contains("Meeting room", "Study room")));
    }

    @Test
    void updatesChangeOnlyTheGivenFieldsAndNeverTheOrganization() throws Exception {
        UUID erin = registerUser("erin@example.com");
        UUID orgB = createOrganization(erin, "org-b");
        UUID resource = createResource(orgA, "Lab 1");

        patchAs(aliceSession, "/api/v1/resources/" + resource,
                "{\"capacity\":45,\"location\":\"Floor 2\",\"organizationId\":\"" + orgB + "\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.capacity").value(45))
                .andExpect(jsonPath("$.location").value("Floor 2")).andExpect(jsonPath("$.name").value("Lab 1"))
                .andExpect(jsonPath("$.organizationId").value(orgA.toString()));

        assertThat(jdbc.queryForObject("select organization_id from resources where id = ?", UUID.class, resource))
                .isEqualTo(orgA);
    }

    @Test
    void updatesAreValidated() throws Exception {
        UUID resource = createResource(orgA, "Lab 1");
        createResource(orgA, "Lab 2");
        String url = "/api/v1/resources/" + resource;

        patchAs(aliceSession, url, "{\"capacity\":-5}").andExpect(status().isBadRequest());
        patchAs(aliceSession, url, "{\"name\":\"   \"}").andExpect(status().isBadRequest());
        patchAs(aliceSession, url, "{\"timeZone\":\"+02:00\"}").andExpect(status().isBadRequest());
        patchAs(aliceSession, url, "{\"name\":\"lab 2\"}").andExpect(status().isConflict());
        patchAs(aliceSession, url, "{\"description\":\"\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.description").doesNotExist());
    }

    @Test
    void deactivatedResourcesDisappearForOrdinaryMembersButNotForAdministrators() throws Exception {
        UUID resource = createResource(orgA, "Lab 1");
        createResource(orgA, "Lab 2");

        patchAs(aliceSession, "/api/v1/resources/" + resource + "/status", "{\"status\":\"INACTIVE\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("INACTIVE"));

        getAs(daveSession, "/api/v1/resources/" + resource).andExpect(status().isNotFound());
        getAs(daveSession, "/api/v1/resources/" + resource + "/availability").andExpect(status().isNotFound());
        getAs(daveSession, "/api/v1/resources").andExpect(status().isOk()).andExpect(jsonPath("$.content[*].name", contains("Lab 2")));
        getAs(daveSession, "/api/v1/resources?status=INACTIVE").andExpect(jsonPath("$.content", hasSize(0)));

        getAs(aliceSession, "/api/v1/resources/" + resource).andExpect(status().isOk());
        getAs(aliceSession, "/api/v1/resources").andExpect(jsonPath("$.content", hasSize(2)));
        getAs(aliceSession, "/api/v1/resources?status=INACTIVE").andExpect(jsonPath("$.content[*].name", contains("Lab 1")));

        patchAs(aliceSession, "/api/v1/resources/" + resource + "/status", "{\"status\":\"ACTIVE\"}").andExpect(status().isOk());
        getAs(daveSession, "/api/v1/resources/" + resource).andExpect(status().isOk());
        // Deactivation is soft: the row and its history stay.
        assertThat(jdbc.queryForObject("select count(*) from resources where id = ?", Integer.class, resource)).isEqualTo(1);
    }

    @Test
    void underMaintenanceResourcesStayVisibleAndAreFlagged() throws Exception {
        UUID resource = createResource(orgA, "Lab 1");
        patchAs(aliceSession, "/api/v1/resources/" + resource + "/status", "{\"status\":\"UNDER_MAINTENANCE\"}")
                .andExpect(status().isOk());

        getAs(daveSession, "/api/v1/resources/" + resource).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UNDER_MAINTENANCE"));
    }

    @Test
    void listFiltersByCategoryLocationCapacityAndStatus() throws Exception {
        resourceRepository.saveAndFlush(new Resource(orgA, "Lab 1", null, "Computer lab", "North Wing", 30, "UTC"));
        resourceRepository.saveAndFlush(new Resource(orgA, "Room 7", null, "Study room", "North Wing", 6, "UTC"));
        resourceRepository.saveAndFlush(new Resource(orgA, "Hall", null, "Seminar hall", "South Campus", 200, "UTC"));
        UUID broken = createResource(orgA, "Projector");
        setStatus(broken, ResourceStatus.UNDER_MAINTENANCE);

        getAs(daveSession, "/api/v1/resources?category=study ROOM").andExpect(jsonPath("$.content[*].name", contains("Room 7")));
        getAs(daveSession, "/api/v1/resources?location=north").andExpect(jsonPath("$.content[*].name", contains("Lab 1", "Room 7")));
        getAs(daveSession, "/api/v1/resources?minCapacity=100").andExpect(jsonPath("$.content[*].name", contains("Hall")));
        getAs(daveSession, "/api/v1/resources?status=UNDER_MAINTENANCE").andExpect(jsonPath("$.content[*].name", contains("Projector")));
        getAs(daveSession, "/api/v1/resources?location=Nor_h").andExpect(jsonPath("$.content", hasSize(0))); // _ is literal, not a wildcard
        getAs(daveSession, "/api/v1/resources?organizationId=" + orgA + "&category=Computer lab&minCapacity=30")
                .andExpect(jsonPath("$.content[*].name", contains("Lab 1")));
    }

    @Test
    void listIsPagedAndSortedByName() throws Exception {
        for (String name : new String[] { "delta", "Alpha", "charlie", "Bravo", "echo" }) {
            createResource(orgA, name);
        }

        getAs(daveSession, "/api/v1/resources?size=2&page=0").andExpect(jsonPath("$.content[*].name", contains("Alpha", "Bravo")))
                .andExpect(jsonPath("$.totalElements").value(5)).andExpect(jsonPath("$.totalPages").value(3));
        getAs(daveSession, "/api/v1/resources?size=2&page=2").andExpect(jsonPath("$.content[*].name", contains("echo")));
        getAs(daveSession, "/api/v1/resources?size=1000").andExpect(jsonPath("$.size").value(100)); // capped
    }

    @Test
    void membersOfSeveralOrganizationsSeeBothButOnlyTheirOwn() throws Exception {
        UUID erin = registerUser("erin@example.com");
        UUID orgB = createOrganization(erin, "org-b");
        UUID orgC = createOrganization(registerUser("frank@example.com"), "org-c");
        addMember(orgB, dave, Role.USER);
        createResource(orgA, "In A");
        createResource(orgB, "In B");
        createResource(orgC, "In C");

        getAs(daveSession, "/api/v1/resources").andExpect(jsonPath("$.content[*].name", containsInAnyOrder("In A", "In B")));
        getAs(daveSession, "/api/v1/resources?organizationId=" + orgB).andExpect(jsonPath("$.content[*].name", contains("In B")));
        getAs(daveSession, "/api/v1/resources?organizationId=" + orgC).andExpect(status().isForbidden());
    }

    @Test
    void anUnknownResourceIdIsIndistinguishableFromAForeignOne() throws Exception {
        UUID erin = registerUser("erin@example.com");
        UUID foreign = createResource(createOrganization(erin, "org-b"), "Secret");

        String unknown = getAs(daveSession, "/api/v1/resources/" + UUID.randomUUID()).andExpect(status().isForbidden())
                .andReturn().getResponse().getContentAsString();
        String other = getAs(daveSession, "/api/v1/resources/" + foreign).andExpect(status().isForbidden())
                .andReturn().getResponse().getContentAsString();

        assertThat(unknown).isEqualTo(other);
    }

    @Test
    void anonymousRequestsAreRejected() throws Exception {
        UUID resource = createResource(orgA, "Lab 1");

        mvc.perform(get("/api/v1/resources")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/resources/" + resource)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/resources/" + resource + "/availability")).andExpect(status().isUnauthorized());
    }

    @Test
    void theResponseNeverExposesInternals() throws Exception {
        UUID resource = createResource(orgA, "Lab 1");

        String body = getAs(daveSession, "/api/v1/resources/" + resource).andExpect(status().isOk())
                .andExpect(jsonPath("$.canManage").value(false)).andReturn().getResponse().getContentAsString();

        assertThat(body).doesNotContain("password").doesNotContain("hibernate").doesNotContain("handler");
    }
}
