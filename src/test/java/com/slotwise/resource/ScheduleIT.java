package com.slotwise.resource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.ResultActions;

import com.slotwise.organization.Role;

class ScheduleIT extends ResourceIntegrationTest {

    private UUID orgA, resource;
    private MockHttpSession aliceS, daveS;

    @BeforeEach
    void fixtures() throws Exception {
        UUID alice = registerUser("alice@example.com");
        UUID dave = registerUser("dave@example.com");
        orgA = createOrganization(alice, "org-a");
        addMember(orgA, dave, Role.USER);
        resource = createResource(orgA, "Lab", "Europe/Berlin");
        aliceS = login("alice@example.com");
        daveS = login("dave@example.com");
    }

    private ResultActions putSchedule(MockHttpSession session, String body) throws Exception {
        return mvc.perform(put("/api/v1/resources/" + resource + "/schedule").session(session).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private int rows() {
        return jdbc.queryForObject("select count(*) from resource_schedules where resource_id = ?", Integer.class, resource);
    }

    @Test
    void aNewResourceIsClosedEveryDayAndAllSevenDaysAreReported() throws Exception {
        getAs(daveS, "/api/v1/resources/" + resource + "/schedule").andExpect(status().isOk())
                .andExpect(jsonPath("$.timeZone").value("Europe/Berlin"))
                .andExpect(jsonPath("$.days", hasSize(7)))
                .andExpect(jsonPath("$.days[0].dayOfWeek").value("MONDAY"))
                .andExpect(jsonPath("$.days[6].dayOfWeek").value("SUNDAY"))
                .andExpect(jsonPath("$.days[*].closed", org.hamcrest.Matchers.everyItem(org.hamcrest.Matchers.is(true))));
    }

    @Test
    void theExampleWeekIsSavedAndReadBack() throws Exception {
        putSchedule(aliceS, weekJson(
                openDayJson("MONDAY", "09:00-18:00"), openDayJson("TUESDAY", "09:00-18:00"),
                openDayJson("WEDNESDAY", "09:00-18:00"), openDayJson("THURSDAY", "09:00-18:00"),
                openDayJson("FRIDAY", "09:00-18:00"), openDayJson("SATURDAY", "10:00-14:00"), closedDayJson("SUNDAY")))
                .andExpect(status().isOk());

        getAs(daveS, "/api/v1/resources/" + resource + "/schedule").andExpect(status().isOk())
                .andExpect(jsonPath("$.days[0].closed").value(false))
                .andExpect(jsonPath("$.days[0].intervals[0].opensAt").value("09:00:00"))
                .andExpect(jsonPath("$.days[0].intervals[0].closesAt").value("18:00:00"))
                .andExpect(jsonPath("$.days[5].intervals[0].opensAt").value("10:00:00"))
                .andExpect(jsonPath("$.days[6].closed").value(true))
                .andExpect(jsonPath("$.days[6].intervals", hasSize(0)));
        assertThat(rows()).isEqualTo(6);
    }

    @Test
    void severalIntervalsPerDayAreSupportedAndAdjacentOnesAreAllowed() throws Exception {
        putSchedule(aliceS, weekJson(openDayJson("MONDAY", "13:00-18:00", "08:00-12:00", "12:00-13:00")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.days[0].intervals", hasSize(3)))
                .andExpect(jsonPath("$.days[0].intervals[0].opensAt").value("08:00:00"));

        assertThat(rows()).isEqualTo(3);
    }

    @Test
    void replacingTheScheduleRemovesTheOldOneCompletely() throws Exception {
        putSchedule(aliceS, weekJson(openDayJson("MONDAY", "09:00-18:00"), openDayJson("TUESDAY", "09:00-18:00"))).andExpect(status().isOk());

        putSchedule(aliceS, weekJson(openDayJson("MONDAY", "10:00-11:00"))).andExpect(status().isOk());

        assertThat(rows()).isEqualTo(1);
        getAs(daveS, "/api/v1/resources/" + resource + "/schedule").andExpect(jsonPath("$.days[1].closed").value(true))
                .andExpect(jsonPath("$.days[0].intervals[0].opensAt").value("10:00:00"));
        putSchedule(aliceS, weekJson()).andExpect(status().isOk());
        assertThat(rows()).isZero();
    }

    @Test
    void invalidSchedulesAreRejectedAndLeaveTheExistingScheduleUntouched() throws Exception {
        putSchedule(aliceS, weekJson(openDayJson("MONDAY", "09:00-18:00"))).andExpect(status().isOk());

        putSchedule(aliceS, weekJson(openDayJson("MONDAY", "09:00-13:00", "12:00-18:00"))).andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("overlap")));
        putSchedule(aliceS, weekJson(openDayJson("MONDAY", "18:00-09:00"))).andExpect(status().isUnprocessableEntity());
        putSchedule(aliceS, weekJson(openDayJson("SATURDAY", "22:00-02:00"))).andExpect(status().isUnprocessableEntity());
        putSchedule(aliceS, weekJson(openDayJson("MONDAY", "09:00-09:00"))).andExpect(status().isUnprocessableEntity());
        putSchedule(aliceS, weekJson(openDayJson("MONDAY", "09:00-23:59"), closedDayJson("MONDAY"))).andExpect(status().isUnprocessableEntity());
        putSchedule(aliceS, weekJson("{\"dayOfWeek\":\"MONDAY\",\"closed\":true,\"intervals\":[{\"opensAt\":\"09:00\",\"closesAt\":\"10:00\"}]}"))
                .andExpect(status().isUnprocessableEntity());
        putSchedule(aliceS, weekJson("{\"dayOfWeek\":\"MONDAY\",\"closed\":false,\"intervals\":[]}")).andExpect(status().isUnprocessableEntity());

        assertThat(rows()).isEqualTo(1);
    }

    @Test
    void malformedScheduleRequestsAreBadRequests() throws Exception {
        putSchedule(aliceS, weekJson("{\"dayOfWeek\":\"MONDAY\",\"closed\":false,\"intervals\":[{\"opensAt\":\"25:00\",\"closesAt\":\"26:00\"}]}"))
                .andExpect(status().isBadRequest());
        putSchedule(aliceS, weekJson("{\"dayOfWeek\":\"FUNDAY\",\"closed\":true}")).andExpect(status().isBadRequest());
        putSchedule(aliceS, "{}").andExpect(status().isBadRequest());
        putSchedule(aliceS, "{\"days\":[{\"closed\":true}]}").andExpect(status().isBadRequest());
    }

    @Test
    void theDatabaseRefusesOverlappingOrInvalidIntervals() {
        jdbc.update("insert into resource_schedules (resource_id, day_of_week, opens_at, closes_at) values (?, 1, '09:00', '12:00')", resource);

        // overlap on the same day: exclusion constraint
        assertThatThrownBy(() -> jdbc.update("insert into resource_schedules (resource_id, day_of_week, opens_at, closes_at) values (?, 1, '11:59', '13:00')", resource))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ex_resource_schedules_no_overlap");
        // adjacent is fine, and so is the same time on another day
        jdbc.update("insert into resource_schedules (resource_id, day_of_week, opens_at, closes_at) values (?, 1, '12:00', '13:00')", resource);
        jdbc.update("insert into resource_schedules (resource_id, day_of_week, opens_at, closes_at) values (?, 2, '09:00', '12:00')", resource);
        // ordering, day range, overnight, seconds
        assertThatThrownBy(() -> jdbc.update("insert into resource_schedules (resource_id, day_of_week, opens_at, closes_at) values (?, 3, '12:00', '09:00')", resource))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_resource_schedules_order");
        assertThatThrownBy(() -> jdbc.update("insert into resource_schedules (resource_id, day_of_week, opens_at, closes_at) values (?, 8, '09:00', '12:00')", resource))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_resource_schedules_day");
        assertThatThrownBy(() -> jdbc.update("insert into resource_schedules (resource_id, day_of_week, opens_at, closes_at) values (?, 3, '09:00', '24:00')", resource))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_resource_schedules_day_bounds");
        assertThatThrownBy(() -> jdbc.update("insert into resource_schedules (resource_id, day_of_week, opens_at, closes_at) values (?, 3, '09:00:30', '12:00')", resource))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_resource_schedules_minutes");
        assertThat(rows()).isEqualTo(3);
    }

    @Test
    void aTimeZoneChangeKeepsTheLocalHoursAsEntered() throws Exception {
        putSchedule(aliceS, weekJson(openDayJson("MONDAY", "09:00-18:00"))).andExpect(status().isOk());

        patchAs(aliceS, "/api/v1/resources/" + resource, "{\"timeZone\":\"America/New_York\"}").andExpect(status().isOk());

        getAs(daveS, "/api/v1/resources/" + resource + "/schedule").andExpect(jsonPath("$.timeZone").value("America/New_York"))
                .andExpect(jsonPath("$.days[0].intervals[0].opensAt").value("09:00:00"));
    }

    @Test
    void concurrentScheduleReplacementsNeverCorruptTheSchedule() throws Exception {
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(6);
        java.util.concurrent.CountDownLatch go = new java.util.concurrent.CountDownLatch(1);
        java.util.List<java.util.concurrent.Future<Integer>> results = new java.util.ArrayList<>();
        for (int i = 0; i < 6; i++) {
            String body = weekJson(openDayJson("MONDAY", "0" + (i + 1) + ":00-1" + i + ":00"));
            results.add(pool.submit(() -> {
                go.await();
                return putSchedule(aliceS, body).andReturn().getResponse().getStatus();
            }));
        }
        go.countDown();
        for (java.util.concurrent.Future<Integer> result : results) {
            assertThat(result.get()).isEqualTo(200);
        }
        pool.shutdown();

        // Exactly one writer's schedule survives, intact.
        assertThat(rows()).isEqualTo(1);
    }
}
