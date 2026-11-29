package com.slotwise.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.TimeZone;
import java.util.UUID;

import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpSession;

import com.slotwise.waitlist.WaitlistIntegrationTest;

/**
 * The rendered pages, with the JVM default zone set to each of Asia/Kolkata, America/New_York and UTC. Stored instants are
 * fixed; the page must show the same UTC text in every zone, including instants that fall on a different calendar date
 * in the server's zone (Kolkata is UTC+05:30, New York UTC-05:00 in November and UTC-04:00 in June).
 */
@ResourceLock(value = Resources.TIME_ZONE, mode = ResourceAccessMode.READ_WRITE)
class TimeDisplayWebIT extends WaitlistIntegrationTest {

    /** An offer-expiry instant on 2090-06-16 04:15 in Kolkata and 18:45 on the same day in New York. */
    private static final Instant OFFER_EXPIRY = Instant.parse("2090-06-15T22:45:00Z");
    /** 02:00 the next day in Kolkata, 15:30 the same day in New York. */
    private static final Instant CREATED = Instant.parse("2026-11-23T20:30:00Z");
    /** 05:45 the same day in Kolkata, 19:15 the previous day in New York. */
    private static final Instant CLOSED = Instant.parse("2026-11-24T00:15:00Z");

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }

    private String page(MockHttpSession session, String url) throws Exception {
        return mvc.perform(get(url).session(session)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    @ParameterizedTest
    @ValueSource(strings = { "Asia/Kolkata", "America/New_York", "UTC" })
    void everyUtcLabelOnTheAffectedPagesShowsTheStoredInstantInUtc(String zone) throws Exception {
        // Build the state under the JVM's own zone, then pin the stored instants to fixed values.
        UUID[] ids = occupiedByAliceWithBobAndCarolWaiting(at(5, "10:00"), at(5, "11:00"));
        cancelReservation(alice, ids[0]).andExpect(status().isOk());      // Bob is offered; Carol still waits
        cancelEntry(carol, ids[2]).andExpect(status().isOk());             // Carol leaves: a closed entry
        UUID bobHold = holdOf(ids[1]);
        jdbc.update("update reservations set cancelled_at = ? where id = ?", utc(CLOSED), ids[0]);
        jdbc.update("update reservations set offer_expires_at = ? where id = ?", utc(OFFER_EXPIRY), bobHold);
        jdbc.update("update waitlist_entries set offer_expires_at = ?, created_at = ? where id = ?", utc(OFFER_EXPIRY),
                utc(CREATED), ids[1]);
        jdbc.update("update waitlist_entries set closed_at = ?, created_at = ? where id = ?", utc(CLOSED), utc(CREATED), ids[2]);
        jdbc.update("update notifications set created_at = ? where user_id = ?", utc(CREATED), bobId);
        jdbc.update("update organizations set created_at = ? where id = ?", utc(CLOSED), orgId);

        TimeZone original = TimeZone.getDefault();
        try {
            TimeZone.setDefault(TimeZone.getTimeZone(zone));

            String entry = page(bob, "/waitlist/" + ids[1]);                       // offer expiry + joined
            assertThat(entry).contains("Accept before <strong>2090-06-15 22:45 UTC</strong>")
                    .contains("2026-11-23 20:30 UTC");
            assertThat(entry).as("offer expiry row").contains("2090-06-15 22:45 UTC");

            String mine = page(bob, "/waitlist");                                  // my waitlist: offer expiry
            assertThat(mine).contains("Accept before <strong>2090-06-15 22:45 UTC</strong>");

            String queue = page(admin, "/resources/" + resourceId + "/waitlist");  // manager queue: expiry + created
            assertThat(queue).contains("2090-06-15 22:45 UTC").contains("2026-11-23 20:30 UTC");

            String notifications = page(bob, "/notifications");
            assertThat(notifications).contains("2026-11-23 20:30 UTC");

            String closed = page(carol, "/waitlist/" + ids[2]);                    // closed entry: ended
            assertThat(closed).contains("2026-11-24 00:15 UTC");

            String cancelled = page(alice, "/reservations/" + ids[0]);             // reservation cancelled at
            assertThat(cancelled).contains("2026-11-24 00:15 (UTC)");

            String organization = page(admin, "/organizations/" + orgId);          // created date (UTC)
            assertThat(organization).contains("2026-11-24");

            // None of the shifted values the server's own zone would have produced may appear.
            String all = entry + mine + queue + notifications + closed + cancelled;
            assertThat(all).doesNotContain("2090-06-16 04:15").doesNotContain("2090-06-15 18:45")
                    .doesNotContain("2026-11-24 02:00").doesNotContain("2026-11-23 15:30")
                    .doesNotContain("2026-11-24 05:45").doesNotContain("2026-11-23 19:15");
            assertThat(organization).doesNotContain("2026-11-23</");
        } finally {
            TimeZone.setDefault(original);
        }
    }
}
