package com.slotwise.reservation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;

import com.slotwise.organization.Role;

class ReservationAvailabilityIT extends ReservationIntegrationTest {

    private UUID alice, bob, orgA, lab;
    private MockHttpSession aliceS, bobS;

    @BeforeEach
    void fixtures() throws Exception {
        alice = registerUser("alice@example.com");
        bob = registerUser("bob@example.com");
        orgA = createOrganization(alice, "org-a");
        addMember(orgA, bob, Role.USER);
        lab = createResource(orgA, "Lab");
        openAllWeek(lab, "09:00", "18:00");
        aliceS = login("alice@example.com");
        bobS = login("bob@example.com");
    }

    private String availability(int daysAhead) {
        return "/api/v1/resources/" + lab + "/availability?date=" + day(daysAhead);
    }

    @Test
    void scheduleMaintenanceAndReservationsAreAllSubtracted() throws Exception {
        addMaintenance(lab, day(2) + "T12:00:00Z", day(2) + "T13:30:00Z", "Repairs");
        bookOk(bobS, lab, at(2, "10:00"), at(2, "11:00"));

        getAs(bobS, availability(2)).andExpect(status().isOk())
                .andExpect(jsonPath("$.operatingHours", hasSize(1)))
                .andExpect(jsonPath("$.reserved", hasSize(1)))
                .andExpect(jsonPath("$.reserved[0].start").value("10:00:00"))
                .andExpect(jsonPath("$.available", hasSize(3)))
                .andExpect(jsonPath("$.available[0].start").value("09:00:00")).andExpect(jsonPath("$.available[0].end").value("10:00:00"))
                .andExpect(jsonPath("$.available[1].start").value("11:00:00")).andExpect(jsonPath("$.available[1].end").value("12:00:00"))
                .andExpect(jsonPath("$.available[2].start").value("13:30:00")).andExpect(jsonPath("$.available[2].end").value("18:00:00"))
                .andExpect(jsonPath("$.unavailableReason").doesNotExist());
    }

    @Test
    void availabilityReflectsBookingAndCancellationImmediately() throws Exception {
        getAs(bobS, availability(2)).andExpect(jsonPath("$.available", hasSize(1)));

        UUID id = bookOk(bobS, lab, at(2, "10:00"), at(2, "11:00"));
        getAs(bobS, availability(2)).andExpect(jsonPath("$.available", hasSize(2))).andExpect(jsonPath("$.reserved", hasSize(1)));

        postAs(bobS, "/api/v1/reservations/" + id + "/cancel", "{}").andExpect(status().isOk());
        getAs(bobS, availability(2)).andExpect(jsonPath("$.available", hasSize(1))).andExpect(jsonPath("$.reserved", hasSize(0)));
    }

    @Test
    void aFullyBookedDayIsReportedAsSuch() throws Exception {
        bookOk(bobS, lab, at(2, "09:00"), at(2, "13:00"));
        bookOk(aliceS, lab, at(2, "13:00"), at(2, "17:00"));
        bookOk(aliceS, lab, at(2, "17:00"), at(2, "18:00"));

        getAs(bobS, availability(2)).andExpect(jsonPath("$.available", hasSize(0)))
                .andExpect(jsonPath("$.unavailableReason").value("FULLY_BOOKED"));
    }

    @Test
    void reservationsOnOtherDaysAndOtherResourcesDoNotAffectTheDay() throws Exception {
        UUID other = createResource(orgA, "Other");
        openAllWeek(other, "09:00", "18:00");
        bookOk(bobS, lab, at(3, "10:00"), at(3, "11:00"));
        bookOk(bobS, other, at(2, "10:00"), at(2, "11:00"));

        getAs(bobS, availability(2)).andExpect(jsonPath("$.reserved", hasSize(0))).andExpect(jsonPath("$.available", hasSize(1)));
    }

    @Test
    void reservationsAreSubtractedAtTheCorrectLocalTimeInTheResourcesZone() throws Exception {
        UUID berlin = createResource(orgA, "Berlin lab", "Europe/Berlin");
        openAllWeek(berlin, "09:00", "18:00");
        LocalDate date = day(5);
        // 12:00 Berlin local, however the machine and database zones are configured.
        book(bobS, berlin, date + "T12:00", date + "T13:00", "avail-tz-0001").andExpect(status().isCreated());

        getAs(bobS, "/api/v1/resources/" + berlin + "/availability?date=" + date)
                .andExpect(jsonPath("$.reserved[0].start").value("12:00:00"))
                .andExpect(jsonPath("$.reserved[0].startInstant")
                        .value(LocalDateTime.of(date, java.time.LocalTime.NOON).atZone(ZoneId.of("Europe/Berlin")).toInstant().toString()))
                .andExpect(jsonPath("$.available[0].end").value("12:00:00"))
                .andExpect(jsonPath("$.available[1].start").value("13:00:00"));
    }

    @Test
    void reservationsKeepExactInstantsInPostgres() throws Exception {
        UUID id = bookOk(bobS, lab, at(2, "10:00"), at(2, "11:00"));

        // Read through two independent paths: Hibernate and a raw SQL cast in UTC.
        Reservation loaded = reservationRepository.findById(id).orElseThrow();
        assertThat(loaded.getStartsAt()).isEqualTo(Instant.parse(day(2) + "T10:00:00Z"));
        assertThat(jdbc.queryForObject("select extract(epoch from starts_at)::bigint from reservations where id = ?", Long.class, id))
                .isEqualTo(Instant.parse(day(2) + "T10:00:00Z").getEpochSecond());
        // And LocalTime opening hours survive untouched (no JDBC time-zone shift): 09:00 stays 09:00.
        assertThat(jdbc.queryForObject("select to_char(min(opens_at), 'HH24:MI') from resource_schedules where resource_id = ?",
                String.class, lab)).isEqualTo("09:00");
        assertThat(scheduleRepository.findForDay(lab, (short) DayOfWeek.MONDAY.getValue()).get(0).getOpensAt())
                .isEqualTo(java.time.LocalTime.of(9, 0));
    }
}
