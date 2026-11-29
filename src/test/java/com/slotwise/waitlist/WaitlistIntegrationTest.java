package com.slotwise.waitlist;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.ResultActions;

import com.jayway.jsonpath.JsonPath;
import com.slotwise.organization.Role;
import com.slotwise.reservation.ReservationIntegrationTest;

/**
 * Fixtures for waitlist tests: one organization with an administrator and three ordinary members, one UTC resource
 * open around the clock, and helpers for the waitlist API. Times are relative to the real clock; offers are
 * expired by moving their stored expiry into the past, so no test sleeps.
 */
public abstract class WaitlistIntegrationTest extends ReservationIntegrationTest {

    @Autowired
    WaitlistWorker worker;
    @Autowired
    WaitlistOperations operations;
    @Autowired
    WaitlistRepository waitlistRepository;

    protected UUID orgId;
    protected UUID resourceId;
    protected UUID adminId;
    protected UUID aliceId;
    protected UUID bobId;
    protected UUID carolId;
    protected MockHttpSession admin;
    protected MockHttpSession alice;
    protected MockHttpSession bob;
    protected MockHttpSession carol;

    @BeforeEach
    void waitlistWorld() throws Exception {
        adminId = registerUser("admin@wl.test");
        orgId = createOrganization(adminId, "wl-org");
        aliceId = registerUser("alice@wl.test");
        bobId = registerUser("bob@wl.test");
        carolId = registerUser("carol@wl.test");
        addMember(orgId, aliceId, Role.USER);
        addMember(orgId, bobId, Role.USER);
        addMember(orgId, carolId, Role.USER);
        resourceId = createResource(orgId, "Lab");
        openAllWeek(resourceId, "00:00", "23:59");
        admin = login("admin@wl.test");
        alice = login("alice@wl.test");
        bob = login("bob@wl.test");
        carol = login("carol@wl.test");
    }

    /** One sweep of the background worker, run synchronously. */
    protected int runWorker() {
        return worker.runOnce();
    }

    // ---- API helpers --------------------------------------------------------------------------------

    protected ResultActions join(MockHttpSession session, UUID resource, String start, String end) throws Exception {
        return postAs(session, "/api/v1/resources/" + resource + "/waitlist", json("start", start, "end", end));
    }

    /** Joins the default resource's waitlist and returns the entry id, asserting 201. */
    protected UUID joinOk(MockHttpSession session, String start, String end) throws Exception {
        String body = join(session, resourceId, start, end).andExpect(status().isCreated()).andReturn().getResponse()
                .getContentAsString();
        return UUID.fromString(JsonPath.read(body, "$.id"));
    }

    protected ResultActions accept(MockHttpSession session, UUID entryId) throws Exception {
        return postAs(session, "/api/v1/waitlist/" + entryId + "/accept", "{}");
    }

    protected ResultActions decline(MockHttpSession session, UUID entryId) throws Exception {
        return postAs(session, "/api/v1/waitlist/" + entryId + "/decline", "{}");
    }

    protected ResultActions cancelEntry(MockHttpSession session, UUID entryId) throws Exception {
        return postAs(session, "/api/v1/waitlist/" + entryId + "/cancel", "{}");
    }

    protected ResultActions cancelReservation(MockHttpSession session, UUID reservationId) throws Exception {
        return postAs(session, "/api/v1/reservations/" + reservationId + "/cancel", "{}");
    }

    // ---- state helpers (straight from the database) ---------------------------------------------------

    protected String entryStatus(UUID entryId) {
        return jdbc.queryForObject("select status from waitlist_entries where id = ?", String.class, entryId);
    }

    protected UUID holdOf(UUID entryId) {
        return jdbc.queryForObject("select reservation_id from waitlist_entries where id = ?", UUID.class, entryId);
    }

    protected String reservationStatus(UUID reservationId) {
        return jdbc.queryForObject("select status from reservations where id = ?", String.class, reservationId);
    }

    protected int count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    /** Pretends the offer's time ran out (both the entry's and the hold's stored expiry). */
    protected void expireOffer(UUID entryId) {
        jdbc.update("update reservations set offer_expires_at = now() - interval '1 minute' "
                + "where id = (select reservation_id from waitlist_entries where id = ?)", entryId);
        jdbc.update("update waitlist_entries set offer_expires_at = now() - interval '1 minute' where id = ?", entryId);
    }

    /** Reservations that occupy time (CONFIRMED or OFFERED) whose intervals overlap (must always be 0). */
    protected int overlappingBlockingPairs() {
        return count("""
                select count(*) from reservations a join reservations b
                  on a.resource_id = b.resource_id and a.id < b.id
                 and a.status in ('CONFIRMED', 'OFFERED') and b.status in ('CONFIRMED', 'OFFERED')
                 and tstzrange(a.starts_at, a.ends_at, '[)') && tstzrange(b.starts_at, b.ends_at, '[)')
                """);
    }

    protected int notifications(UUID userId, String type) {
        return count("select count(*) from notifications where user_id = ? and type = ?", userId, type);
    }

    /** Alice books the slot, Bob and Carol queue behind her for exactly the same time; returns [reservation, bobEntry, carolEntry]. */
    protected UUID[] occupiedByAliceWithBobAndCarolWaiting(String start, String end) throws Exception {
        UUID reservation = bookOk(alice, resourceId, start, end);
        UUID bobEntry = joinOk(bob, start, end);
        UUID carolEntry = joinOk(carol, start, end);
        return new UUID[] { reservation, bobEntry, carolEntry };
    }
}
