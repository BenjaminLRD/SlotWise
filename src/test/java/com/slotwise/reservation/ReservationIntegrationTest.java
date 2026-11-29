package com.slotwise.reservation;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.ResultActions;

import com.jayway.jsonpath.JsonPath;
import com.slotwise.resource.ResourceIntegrationTest;

/** Fixtures for reservation tests. Resources are in UTC unless stated; times are relative to the real clock. */
public abstract class ReservationIntegrationTest extends ResourceIntegrationTest {

    @Autowired
    protected ReservationRepository reservationRepository;
    @Autowired
    protected ReservationPolicyRepository policyRepository;

    /** A UTC calendar date this many days from today. */
    protected static LocalDate day(int daysAhead) {
        return LocalDate.now(ZoneOffset.UTC).plusDays(daysAhead);
    }

    /** A local date-time string (resource zone) such as {@code 2026-06-12T10:00}. */
    protected static String at(int daysAhead, String time) {
        return day(daysAhead) + "T" + time;
    }

    protected void openAllWeek(UUID resourceId, String from, String to) {
        for (DayOfWeek dayOfWeek : DayOfWeek.values()) {
            openDay(resourceId, dayOfWeek, from, to);
        }
    }

    protected ResultActions book(MockHttpSession session, UUID resourceId, String start, String end, String key)
            throws Exception {
        return mvc.perform(post("/api/v1/reservations").session(session).with(csrf()).header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json("resourceId", resourceId.toString(), "start", start, "end", end)));
    }

    /** Books and returns the new reservation's id, asserting 201. */
    protected UUID bookOk(MockHttpSession session, UUID resourceId, String start, String end) throws Exception {
        String body = book(session, resourceId, start, end, UUID.randomUUID().toString()).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return UUID.fromString(JsonPath.read(body, "$.id"));
    }

    /** Inserts a confirmed reservation directly, bypassing the booking rules (for setting up edge cases). */
    protected UUID insertConfirmed(UUID organizationId, UUID resourceId, UUID userId, Instant start, Instant end) {
        return reservationRepository.saveAndFlush(new Reservation(organizationId, resourceId, userId, start, end,
                UUID.randomUUID().toString(), RequestFingerprint.of(resourceId, start, end))).getId();
    }

    protected int confirmedCount(UUID resourceId) {
        return jdbc.queryForObject("select count(*) from reservations where resource_id = ? and status = 'CONFIRMED'",
                Integer.class, resourceId);
    }

    /** Number of pairs of confirmed reservations of one resource whose intervals overlap (must always be 0). */
    protected int overlappingPairs() {
        return jdbc.queryForObject("""
                select count(*) from reservations a join reservations b
                  on a.resource_id = b.resource_id and a.id < b.id
                 and a.status = 'CONFIRMED' and b.status = 'CONFIRMED'
                 and tstzrange(a.starts_at, a.ends_at, '[)') && tstzrange(b.starts_at, b.ends_at, '[)')
                """, Integer.class);
    }
}
