package com.slotwise.resource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.DayOfWeek;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;

import com.slotwise.organization.Role;

/** 2026-06-10 is a Wednesday. Berlin is UTC+2 on that date (CEST). */
class AvailabilityIT extends ResourceIntegrationTest {

    private static final String WEDNESDAY = "2026-06-10";

    private UUID orgA;
    private MockHttpSession aliceS, daveS;

    @BeforeEach
    void fixtures() throws Exception {
        UUID alice = registerUser("alice@example.com");
        UUID dave = registerUser("dave@example.com");
        orgA = createOrganization(alice, "org-a");
        addMember(orgA, dave, Role.USER);
        aliceS = login("alice@example.com");
        daveS = login("dave@example.com");
    }

    private String availability(UUID resource, String date) {
        return "/api/v1/resources/" + resource + "/availability" + (date == null ? "" : "?date=" + date);
    }

    @Test
    void maintenanceIsSubtractedFromTheOperatingHours() throws Exception {
        UUID lab = createResource(orgA, "Lab", "UTC");
        openDay(lab, DayOfWeek.WEDNESDAY, "09:00", "18:00");
        addMaintenance(lab, "2026-06-10T12:00:00Z", "2026-06-10T13:30:00Z", "Projector repair");

        getAs(daveS, availability(lab, WEDNESDAY)).andExpect(status().isOk())
                .andExpect(jsonPath("$.date").value(WEDNESDAY))
                .andExpect(jsonPath("$.dayOfWeek").value("WEDNESDAY"))
                .andExpect(jsonPath("$.timeZone").value("UTC"))
                .andExpect(jsonPath("$.operatingHours", hasSize(1)))
                .andExpect(jsonPath("$.operatingHours[0].start").value("09:00:00"))
                .andExpect(jsonPath("$.operatingHours[0].end").value("18:00:00"))
                .andExpect(jsonPath("$.available", hasSize(2)))
                .andExpect(jsonPath("$.available[0].start").value("09:00:00"))
                .andExpect(jsonPath("$.available[0].end").value("12:00:00"))
                .andExpect(jsonPath("$.available[1].start").value("13:30:00"))
                .andExpect(jsonPath("$.available[1].end").value("18:00:00"))
                .andExpect(jsonPath("$.unavailableReason").doesNotExist());
    }

    @Test
    void usersSeeThatMaintenanceExistsButOnlyManagersSeeWhy() throws Exception {
        UUID lab = createResource(orgA, "Lab", "UTC");
        openDay(lab, DayOfWeek.WEDNESDAY, "09:00", "18:00");
        addMaintenance(lab, "2026-06-10T12:00:00Z", "2026-06-10T13:30:00Z", "Projector repair");

        getAs(daveS, availability(lab, WEDNESDAY)).andExpect(jsonPath("$.maintenance", hasSize(1)))
                .andExpect(jsonPath("$.maintenance[0].startsAtLocal").value("2026-06-10T12:00:00"))
                .andExpect(jsonPath("$.maintenance[0].reason").doesNotExist());
        getAs(aliceS, availability(lab, WEDNESDAY)).andExpect(jsonPath("$.maintenance[0].reason").value("Projector repair"));
    }

    @Test
    void theCalculationUsesTheResourcesTimeZoneNotTheServers() throws Exception {
        UUID berlin = createResource(orgA, "Berlin lab", "Europe/Berlin");
        UUID newYork = createResource(orgA, "New York lab", "America/New_York");
        for (UUID lab : new UUID[] { berlin, newYork }) {
            openDay(lab, DayOfWeek.WEDNESDAY, "09:00", "18:00");
            // 10:00Z-11:30Z: 12:00-13:30 in Berlin (UTC+2), 06:00-07:30 in New York (UTC-4).
            addMaintenance(lab, "2026-06-10T10:00:00Z", "2026-06-10T11:30:00Z", "x");
        }

        getAs(daveS, availability(berlin, WEDNESDAY))
                .andExpect(jsonPath("$.operatingHours[0].startInstant").value("2026-06-10T07:00:00Z"))
                .andExpect(jsonPath("$.available", hasSize(2)))
                .andExpect(jsonPath("$.available[0].end").value("12:00:00"))
                .andExpect(jsonPath("$.available[1].start").value("13:30:00"));
        // In New York the maintenance falls before opening (09:00 EDT = 13:00Z), so nothing is removed.
        getAs(daveS, availability(newYork, WEDNESDAY))
                .andExpect(jsonPath("$.operatingHours[0].startInstant").value("2026-06-10T13:00:00Z"))
                .andExpect(jsonPath("$.available", hasSize(1)))
                .andExpect(jsonPath("$.available[0].start").value("09:00:00"))
                .andExpect(jsonPath("$.available[0].end").value("18:00:00"));
    }

    @Test
    void maintenanceCrossingMidnightAffectsBothDays() throws Exception {
        UUID lab = createResource(orgA, "Lab", "UTC");
        openDay(lab, DayOfWeek.TUESDAY, "09:00", "18:00");
        openDay(lab, DayOfWeek.WEDNESDAY, "09:00", "18:00");
        addMaintenance(lab, "2026-06-09T16:00:00Z", "2026-06-10T10:00:00Z", "Overnight works");

        getAs(daveS, availability(lab, "2026-06-09")).andExpect(jsonPath("$.available", hasSize(1)))
                .andExpect(jsonPath("$.available[0].end").value("16:00:00"));
        getAs(daveS, availability(lab, WEDNESDAY)).andExpect(jsonPath("$.available", hasSize(1)))
                .andExpect(jsonPath("$.available[0].start").value("10:00:00"));
        getAs(daveS, availability(lab, "2026-06-11")).andExpect(jsonPath("$.maintenance", hasSize(0)));
    }

    @Test
    void closedDaysAndResourcesWithoutAScheduleHaveNoAvailability() throws Exception {
        UUID lab = createResource(orgA, "Lab", "UTC");
        openDay(lab, DayOfWeek.MONDAY, "09:00", "18:00");

        getAs(daveS, availability(lab, WEDNESDAY)).andExpect(status().isOk())
                .andExpect(jsonPath("$.operatingHours", hasSize(0))).andExpect(jsonPath("$.available", hasSize(0)))
                .andExpect(jsonPath("$.unavailableReason").value("CLOSED"));
        UUID unscheduled = createResource(orgA, "Unscheduled", "UTC");
        getAs(daveS, availability(unscheduled, "2026-06-08")).andExpect(jsonPath("$.unavailableReason").value("CLOSED"));
    }

    @Test
    void maintenanceCoveringTheWholeDayIsReportedAsSuch() throws Exception {
        UUID lab = createResource(orgA, "Lab", "UTC");
        openDay(lab, DayOfWeek.WEDNESDAY, "09:00", "18:00");
        addMaintenance(lab, "2026-06-10T00:00:00Z", "2026-06-11T00:00:00Z", "Deep clean");

        getAs(daveS, availability(lab, WEDNESDAY)).andExpect(jsonPath("$.available", hasSize(0)))
                .andExpect(jsonPath("$.unavailableReason").value("MAINTENANCE_PERIOD"));
    }

    @Test
    void cancelledMaintenanceNoLongerBlocks() throws Exception {
        UUID lab = createResource(orgA, "Lab", "UTC");
        openDay(lab, DayOfWeek.WEDNESDAY, "09:00", "18:00");
        UUID maintenance = addMaintenance(lab, "2026-06-10T12:00:00Z", "2026-06-10T13:30:00Z", "x");
        deleteAs(aliceS, "/api/v1/resources/" + lab + "/maintenance/" + maintenance).andExpect(status().isNoContent());

        getAs(daveS, availability(lab, WEDNESDAY)).andExpect(jsonPath("$.available", hasSize(1)))
                .andExpect(jsonPath("$.maintenance", hasSize(0)));
    }

    @Test
    void aResourceUnderMaintenanceHasNoAvailabilityEvenOnOpenDays() throws Exception {
        UUID lab = createResource(orgA, "Lab", "UTC");
        openDay(lab, DayOfWeek.WEDNESDAY, "09:00", "18:00");
        setStatus(lab, ResourceStatus.UNDER_MAINTENANCE);

        getAs(daveS, availability(lab, WEDNESDAY)).andExpect(status().isOk())
                .andExpect(jsonPath("$.resourceStatus").value("UNDER_MAINTENANCE"))
                .andExpect(jsonPath("$.operatingHours", hasSize(1)))
                .andExpect(jsonPath("$.available", hasSize(0)))
                .andExpect(jsonPath("$.unavailableReason").value("RESOURCE_UNDER_MAINTENANCE"));
    }

    @Test
    void inactiveResourcesAreHiddenFromUsersAndRejectedForManagers() throws Exception {
        UUID lab = createResource(orgA, "Lab", "UTC");
        openDay(lab, DayOfWeek.WEDNESDAY, "09:00", "18:00");
        setStatus(lab, ResourceStatus.INACTIVE);

        getAs(daveS, availability(lab, WEDNESDAY)).andExpect(status().isNotFound());
        getAs(aliceS, availability(lab, WEDNESDAY)).andExpect(status().isUnprocessableEntity());
    }

    @Test
    void requestedDatesAreValidated() throws Exception {
        UUID lab = createResource(orgA, "Lab", "UTC");

        getAs(daveS, availability(lab, "not-a-date")).andExpect(status().isBadRequest());
        getAs(daveS, availability(lab, "2026-02-30")).andExpect(status().isBadRequest());
        getAs(daveS, availability(lab, "1999-12-31")).andExpect(status().isBadRequest());
        getAs(daveS, availability(lab, "2101-01-01")).andExpect(status().isBadRequest());
        getAs(daveS, availability(lab, "2000-01-01")).andExpect(status().isOk());
        getAs(daveS, availability(lab, "2100-12-31")).andExpect(status().isOk());
    }

    @Test
    void theDateDefaultsToTodayInTheResourcesZone() throws Exception {
        UUID lab = createResource(orgA, "Lab", "Pacific/Kiritimati"); // UTC+14

        String date = com.jayway.jsonpath.JsonPath.read(getAs(daveS, availability(lab, null)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(), "$.date");

        assertThat(date).isEqualTo(java.time.LocalDate.now(java.time.ZoneId.of("Pacific/Kiritimati")).toString());
    }

    // ---- daylight saving -------------------------------------------------------------------------------

    @Test
    void theSpringForwardDayIsOneRealHourShorterAtTheSameLocalHours() throws Exception {
        UUID lab = createResource(orgA, "Lab", "Europe/Berlin");
        openDay(lab, DayOfWeek.SUNDAY, "01:00", "04:00"); // 2026-03-29: clocks jump 02:00 -> 03:00

        getAs(daveS, availability(lab, "2026-03-29")).andExpect(jsonPath("$.operatingHours[0].start").value("01:00:00"))
                .andExpect(jsonPath("$.operatingHours[0].end").value("04:00:00"))
                .andExpect(jsonPath("$.operatingHours[0].startInstant").value("2026-03-29T00:00:00Z"))
                .andExpect(jsonPath("$.operatingHours[0].endInstant").value("2026-03-29T02:00:00Z"));
    }

    @Test
    void maintenanceOnADstDayIsSubtractedByRealTime() throws Exception {
        UUID lab = createResource(orgA, "Lab", "Europe/Berlin");
        openDay(lab, DayOfWeek.SUNDAY, "01:00", "08:00");
        // 03:00-04:00 local (CEST) = 01:00Z-02:00Z.
        addMaintenance(lab, "2026-03-29T01:00:00Z", "2026-03-29T02:00:00Z", "x");

        getAs(daveS, availability(lab, "2026-03-29")).andExpect(jsonPath("$.available", hasSize(2)))
                .andExpect(jsonPath("$.available[0].start").value("01:00:00"))
                .andExpect(jsonPath("$.available[0].end").value("03:00:00"))
                .andExpect(jsonPath("$.available[1].start").value("04:00:00"))
                .andExpect(jsonPath("$.available[1].end").value("08:00:00"));
    }
}
