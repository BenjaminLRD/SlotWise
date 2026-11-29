package com.slotwise.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.TimeZone;

import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The UTC labels on the waitlist, notification, reservation and organization pages must show UTC whatever the server's
 * default zone is. The JVM default is changed for the duration of each call and always restored; the shared lock on
 * {@link Resources#TIME_ZONE} keeps parallel tests from observing the change. Instants are fixed, so the expectations are
 * deterministic. The laptop that exposed the defect runs in Asia/Kolkata (UTC+05:30).
 */
@ResourceLock(value = Resources.TIME_ZONE, mode = org.junit.jupiter.api.parallel.ResourceAccessMode.READ_WRITE)
class TimeDisplayTest {

    private final TimeDisplay display = new TimeDisplay();

    private static void inZone(String zone, Runnable body) {
        TimeZone original = TimeZone.getDefault();
        try {
            TimeZone.setDefault(TimeZone.getTimeZone(zone));
            body.run();
        } finally {
            TimeZone.setDefault(original);
        }
    }

    /** The reported case: 13:37 UTC was printed as "19:06 UTC"-style local time in Kolkata. */
    @ParameterizedTest
    @ValueSource(strings = { "Asia/Kolkata", "America/New_York", "UTC" })
    void anOrdinaryInstantIsShownInUtc(String zone) {
        inZone(zone, () -> {
            Instant instant = Instant.parse("2026-11-23T13:37:00Z");
            assertThat(display.utc(instant)).isEqualTo("2026-11-23 13:37 UTC");
            assertThat(display.utcStamp(instant)).isEqualTo("2026-11-23 13:37");
            assertThat(display.utcDate(instant)).isEqualTo("2026-11-23");
        });
    }

    /** An offer-expiry style instant that falls on the next calendar day in Kolkata and the previous one in New York. */
    @ParameterizedTest
    @ValueSource(strings = { "Asia/Kolkata", "America/New_York", "UTC" })
    void anInstantNearMidnightKeepsItsUtcDate(String zone) {
        inZone(zone, () -> {
            Instant justAfterMidnight = Instant.parse("2026-11-24T00:15:00Z"); // 05:45 on the 24th in Kolkata, 19:15 on the 23rd in New York
            Instant lateEvening = Instant.parse("2026-11-23T20:30:00Z");       // 02:00 on the 24th in Kolkata
            Instant offerExpiry = Instant.parse("2090-06-15T22:45:00Z");       // 04:15 on the 16th in Kolkata, 18:45 in New York
            assertThat(display.utc(justAfterMidnight)).isEqualTo("2026-11-24 00:15 UTC");
            assertThat(display.utcDate(justAfterMidnight)).isEqualTo("2026-11-24");
            assertThat(display.utc(lateEvening)).isEqualTo("2026-11-23 20:30 UTC");
            assertThat(display.utc(offerExpiry)).isEqualTo("2090-06-15 22:45 UTC");
        });
    }

    @ParameterizedTest
    @ValueSource(strings = { "Asia/Kolkata", "America/New_York", "UTC" })
    void aDaylightSavingInstantIsStillPlainUtc(String zone) {
        inZone(zone, () -> {
            // New York changes clocks at 07:00 UTC on 2026-03-08; Europe changes on 2026-03-29 at 01:00 UTC
            assertThat(display.utc(Instant.parse("2026-03-08T06:59:00Z"))).isEqualTo("2026-03-08 06:59 UTC");
            assertThat(display.utc(Instant.parse("2026-03-08T07:00:00Z"))).isEqualTo("2026-03-08 07:00 UTC");
            assertThat(display.utc(Instant.parse("2026-03-29T01:00:00Z"))).isEqualTo("2026-03-29 01:00 UTC");
        });
    }

    @ParameterizedTest
    @ValueSource(strings = { "Asia/Kolkata", "America/New_York", "UTC" })
    void nothingIsShownForAMissingInstant(String zone) {
        inZone(zone, () -> {
            assertThat(display.utc(null)).isEmpty();
            assertThat(display.utcStamp(null)).isEmpty();
            assertThat(display.utcDate(null)).isEmpty();
        });
    }

    @ParameterizedTest
    @ValueSource(strings = { "Asia/Kolkata", "America/New_York", "UTC" })
    void theDefaultZoneIsRestoredAfterwards(String zone) {
        TimeZone before = TimeZone.getDefault();
        inZone(zone, () -> assertThat(TimeZone.getDefault().getID()).isEqualTo(zone));
        assertThat(TimeZone.getDefault()).isEqualTo(before);
    }
}
