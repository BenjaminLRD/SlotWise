package com.slotwise.resource;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;

import com.slotwise.resource.dto.OperatingInterval;

/**
 * Pure availability arithmetic, with no Spring and no database.
 *
 * <p>Operating hours are recurring <em>local</em> times; they become real instants only for a concrete date
 * in the resource's zone ({@link #operatingIntervals}). Everything that makes a resource unavailable (today:
 * maintenance periods; later: reservations) is an absolute {@link TimeInterval}, and {@link #subtract}
 * removes those from the operating intervals. All intervals are half-open.
 *
 * <p>Daylight saving: a local time that does not exist on that date (spring-forward gap) is moved forward by
 * the length of the gap (02:30 becomes 03:30 when clocks jump 02:00 to 03:00). A local time that occurs twice
 * (autumn overlap) resolves to the first occurrence, the one before the clocks go back. An interval that
 * collapses to nothing is dropped. The effect is that an interval always spans the real time between its
 * (resolved) opening and closing, so a day that is one hour longer or shorter has correspondingly longer or
 * shorter real operating time.
 */
public final class AvailabilityCalculator {

    private AvailabilityCalculator() {
    }

    /** Resolves a local date and time to an instant using the rules described on the class. */
    public static Instant resolve(LocalDate date, LocalTime time, ZoneId zone) {
        return ZonedDateTime.ofLocal(LocalDateTime.of(date, time), zone, null).toInstant();
    }

    /** The real-time extent of a local calendar day: midnight to the next midnight in {@code zone}. */
    public static TimeInterval dayWindow(LocalDate date, ZoneId zone) {
        return new TimeInterval(date.atStartOfDay(zone).toInstant(), date.plusDays(1).atStartOfDay(zone).toInstant());
    }

    /** Converts the day's recurring local intervals into instants for the given date, in order. */
    public static List<TimeInterval> operatingIntervals(LocalDate date, ZoneId zone,
            List<OperatingInterval> localIntervals) {
        List<TimeInterval> result = new ArrayList<>();
        for (OperatingInterval local : localIntervals) {
            Instant start = resolve(date, local.opensAt(), zone);
            Instant end = resolve(date, local.closesAt(), zone);
            if (start.isBefore(end)) {
                result.add(new TimeInterval(start, end));
            }
        }
        result.sort(Comparator.comparing(TimeInterval::start));
        return result;
    }

    /**
     * Removes every blocked interval from every base interval. The result is sorted, non-overlapping and never
     * contains an empty interval. Touching intervals do not block each other (half-open semantics).
     */
    public static List<TimeInterval> subtract(Collection<TimeInterval> base, Collection<TimeInterval> blocked) {
        List<TimeInterval> blockers = blocked.stream().sorted(Comparator.comparing(TimeInterval::start)).toList();
        List<TimeInterval> result = new ArrayList<>();
        for (TimeInterval interval : base.stream().sorted(Comparator.comparing(TimeInterval::start)).toList()) {
            Instant cursor = interval.start();
            for (TimeInterval blocker : blockers) {
                if (!blocker.overlaps(interval)) {
                    continue;
                }
                if (blocker.start().isAfter(cursor)) {
                    result.add(new TimeInterval(cursor, blocker.start()));
                }
                if (blocker.end().isAfter(cursor)) {
                    cursor = blocker.end();
                }
                if (!cursor.isBefore(interval.end())) {
                    break;
                }
            }
            if (cursor.isBefore(interval.end())) {
                result.add(new TimeInterval(cursor, interval.end()));
            }
        }
        return result;
    }
}
