package com.slotwise.analytics;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.mock.web.MockHttpSession;

import com.jayway.jsonpath.JsonPath;
import com.slotwise.organization.Role;
import com.slotwise.reservation.ReservationIntegrationTest;

/**
 * Fixtures for analytics tests. Historical data is written with raw SQL on purpose: analytics must report what is
 * stored, including rows the booking rules would never create (a reservation outside opening hours, a booking made
 * years ago). Organization A has an administrator and an ordinary member; resources are in UTC unless stated.
 */
public abstract class AnalyticsIntegrationTest extends ReservationIntegrationTest {

    protected UUID orgA;
    protected UUID adminA;
    protected UUID memberA;
    protected MockHttpSession admin;

    @BeforeEach
    void analyticsWorld() throws Exception {
        adminA = registerUser("admin-a@an.test");
        orgA = createOrganization(adminA, "org-a");
        memberA = registerUser("member-a@an.test");
        addMember(orgA, memberA, Role.USER);
        admin = login("admin-a@an.test");
    }

    // ---- data helpers ---------------------------------------------------------------------------------

    protected UUID resource(UUID org, String name, String category, String zone, String opens, String closes) {
        UUID id = createResource(org, name, zone);
        jdbc.update("update resources set category = ? where id = ?", category, id);
        if (opens != null) {
            openAllWeek(id, opens, closes);
        }
        return id;
    }

    /** Inserts a reservation row directly. Times are ISO instants such as {@code 2030-03-04T09:00:00Z}. */
    protected UUID reservation(UUID org, UUID resource, UUID user, String start, String end, String status, String key) {
        return jdbc.queryForObject("""
                insert into reservations (organization_id, resource_id, user_id, starts_at, ends_at, status, cancelled_at,
                                          offer_expires_at, idempotency_key, request_fingerprint)
                values (?, ?, ?, ?::timestamptz, ?::timestamptz, ?, case when ? = 'CANCELLED' then now() end,
                        case when ? = 'OFFERED' then now() + interval '1 day' end, ?, 'x')
                returning id
                """, UUID.class, org, resource, user, start, end, status, status, status, key);
    }

    protected UUID confirmed(UUID resource, String start, String end) {
        return reservation(orgOf(resource), resource, memberA, start, end, "CONFIRMED", UUID.randomUUID().toString());
    }

    protected UUID cancelled(UUID resource, String start, String end) {
        return reservation(orgOf(resource), resource, memberA, start, end, "CANCELLED", UUID.randomUUID().toString());
    }

    protected UUID orgOf(UUID resource) {
        return jdbc.queryForObject("select organization_id from resources where id = ?", UUID.class, resource);
    }

    /** A waitlist entry with explicit timestamps (null = not set); {@code reservation} may be null. */
    protected UUID waitlistEntry(UUID resource, String status, String createdAt, String offeredAt, String closedAt,
            String closeReason, UUID reservation, String start) {
        UUID org = orgOf(resource);
        return jdbc.queryForObject("""
                insert into waitlist_entries (organization_id, resource_id, user_id, starts_at, ends_at, status, offered_at,
                                              offer_expires_at, reservation_id, closed_at, close_reason, created_at)
                values (?, ?, ?, ?::timestamptz, ?::timestamptz + interval '1 hour', ?, ?::timestamptz,
                        case when ? = 'OFFERED' then ?::timestamptz + interval '10 minutes' end, ?, ?::timestamptz, ?, ?::timestamptz)
                returning id
                """, UUID.class, org, resource, memberA, start, start, status, offeredAt, status, offeredAt, reservation,
                closedAt, closeReason, createdAt);
    }

    protected int rowCount(String table) {
        return jdbc.queryForObject("select count(*) from " + table, Integer.class);
    }

    // ---- request helpers --------------------------------------------------------------------------------

    protected static final String MARCH_WEEK = "period=CUSTOM&from=2030-03-04&to=2030-03-10";

    protected String body(MockHttpSession session, String url) throws Exception {
        return getAs(session, url).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    protected String orgReport(String kind, String query) throws Exception {
        return body(admin, "/api/v1/organizations/" + orgA + "/analytics/" + kind + "?" + query);
    }

    protected static double num(String json, String path) {
        Object value = JsonPath.read(json, path);
        if (value instanceof java.util.List<?> list) { // a filter expression returns a list: take its only element
            value = list.get(0);
        }
        return ((Number) value).doubleValue();
    }

    protected static Object value(String json, String path) {
        return JsonPath.read(json, path);
    }
}
