package com.slotwise.web;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

import org.springframework.stereotype.Component;

/**
 * Formats absolute instants for pages that label them UTC.
 *
 * <p>Thymeleaf's {@code #temporals.format(instant, pattern)} converts an {@link Instant} in the JVM's default time zone,
 * so a template that appends the word "UTC" to it prints the server's local clock under a UTC label. These methods always
 * convert explicitly to {@link ZoneOffset#UTC} and never consult the default zone. Use them in templates as
 * {@code ${@timeDisplay.utc(x)}}. Times that belong to a resource are not formatted here: they are converted to the
 * resource's own zone in the mappers and shown as local date-times next to that zone's name.
 */
@Component("timeDisplay")
public class TimeDisplay {

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT)
            .withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.ROOT)
            .withZone(ZoneOffset.UTC);

    /** {@code 2026-11-23 13:37} in UTC, without a label; empty for null. */
    public String utcStamp(Instant instant) {
        return instant == null ? "" : STAMP.format(instant);
    }

    /** {@code 2026-11-23 13:37 UTC}; empty for null. */
    public String utc(Instant instant) {
        return instant == null ? "" : STAMP.format(instant) + " UTC";
    }

    /** The calendar date in UTC, {@code 2026-11-23}; empty for null. */
    public String utcDate(Instant instant) {
        return instant == null ? "" : DAY.format(instant);
    }
}
