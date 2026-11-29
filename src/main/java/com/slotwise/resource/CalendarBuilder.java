package com.slotwise.resource;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.zone.ZoneOffsetTransition;
import java.time.zone.ZoneRules;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.slotwise.resource.dto.CalendarResponse.Day;
import com.slotwise.resource.dto.CalendarResponse.DstChange;
import com.slotwise.resource.dto.CalendarResponse.Segment;
import com.slotwise.resource.dto.OperatingInterval;

/**
 * Pure calendar arithmetic (no Spring, no database): turns a week's worth of schedule, maintenance and reserved
 * intervals into per-day segments. It reuses {@link AvailabilityCalculator} for the real work, so the calendar and the
 * single-date availability can never disagree.
 *
 * <p>Days are real local days, [midnight, next midnight) in the resource's zone, so a day may last 23 or 25 hours.
 * Intervals that cross midnight are clipped to each day they touch.
 */
final class CalendarBuilder {

    /** A maintenance period and the reason to show (null when the viewer may not see reasons). */
    record Maintenance(TimeInterval interval, String reason) {
    }

    private CalendarBuilder() {
    }

    /**
     * @param schedule   recurring local opening hours by ISO weekday (1 = Monday)
     * @param bookable   false when the resource is not open for booking (status UNDER_MAINTENANCE): nothing is available
     * @param reserved   every interval that is occupied by a reservation or an offer hold
     */
    static List<Day> build(LocalDate from, int days, ZoneId zone, Map<Integer, List<OperatingInterval>> schedule,
            List<Maintenance> maintenance, List<TimeInterval> reserved, boolean bookable) {
        List<Day> result = new ArrayList<>(days);
        for (int i = 0; i < days; i++) {
            result.add(day(from.plusDays(i), zone, schedule, maintenance, reserved, bookable));
        }
        return result;
    }

    private static Day day(LocalDate date, ZoneId zone, Map<Integer, List<OperatingInterval>> schedule,
            List<Maintenance> maintenance, List<TimeInterval> reserved, boolean bookable) {
        TimeInterval window = AvailabilityCalculator.dayWindow(date, zone);
        List<TimeInterval> operating = AvailabilityCalculator.operatingIntervals(date, zone,
                schedule.getOrDefault(date.getDayOfWeek().getValue(), List.of()));

        List<Maintenance> maintenanceToday = new ArrayList<>();
        for (Maintenance m : maintenance) {
            TimeInterval clipped = intersect(m.interval(), window);
            if (clipped != null) {
                maintenanceToday.add(new Maintenance(clipped, m.reason()));
            }
        }
        List<TimeInterval> reservedToday = clip(reserved, window);

        List<TimeInterval> afterMaintenance = AvailabilityCalculator.subtract(operating,
                maintenanceToday.stream().map(Maintenance::interval).toList());
        List<TimeInterval> free = bookable ? AvailabilityCalculator.subtract(afterMaintenance, reservedToday) : List.of();

        ZoneRules rules = zone.getRules();
        int startWall = wallMinute(window.start(), zone, window, false);
        return new Day(date, date.getDayOfWeek(), window.start(), window.end(),
                (int) Duration.between(window.start(), window.end()).toMinutes(), startWall,
                offset(rules.getOffset(window.start())), offset(rules.getOffset(window.end().minusNanos(1))),
                dstChange(rules, window), operating.isEmpty(),
                segments(operating, window, zone, null), segments(free, window, zone, null),
                segments(reservedToday, window, zone, null), maintenanceSegments(maintenanceToday, window, zone));
    }

    // ---- segments ---------------------------------------------------------------------------------------

    private static List<Segment> segments(List<TimeInterval> intervals, TimeInterval window, ZoneId zone, String reason) {
        return intervals.stream().map(i -> segment(i, window, zone, reason)).toList();
    }

    private static List<Segment> maintenanceSegments(List<Maintenance> list, TimeInterval window, ZoneId zone) {
        return list.stream().map(m -> segment(m.interval(), window, zone, m.reason())).toList();
    }

    private static Segment segment(TimeInterval i, TimeInterval window, ZoneId zone, String reason) {
        return new Segment(i.start(), i.end(), wallMinute(i.start(), zone, window, false),
                wallMinute(i.end(), zone, window, true), elapsed(window.start(), i.start(), false),
                elapsed(window.start(), i.end(), true), reason);
    }

    /** Wall-clock minute of the local day (rounded down for starts, up for ends); the day's end is 1440. */
    static int wallMinute(Instant instant, ZoneId zone, TimeInterval window, boolean isEnd) {
        if (!instant.isBefore(window.end())) {
            return 24 * 60;
        }
        LocalDateTime local = LocalDateTime.ofInstant(instant, zone);
        int minute = local.getHour() * 60 + local.getMinute();
        boolean partial = local.getSecond() > 0 || local.getNano() > 0;
        return isEnd && partial ? Math.min(minute + 1, 24 * 60) : minute;
    }

    /** Elapsed minutes since the day began (rounded down for starts, up for ends). */
    static int elapsed(Instant dayStart, Instant instant, boolean isEnd) {
        long seconds = Duration.between(dayStart, instant).getSeconds();
        long minutes = seconds / 60;
        return (int) (isEnd && seconds % 60 != 0 ? minutes + 1 : minutes);
    }

    // ---- daylight saving ----------------------------------------------------------------------------------

    private static DstChange dstChange(ZoneRules rules, TimeInterval window) {
        ZoneOffsetTransition transition = rules.nextTransition(window.start().minusNanos(1));
        if (transition == null || !transition.getInstant().isBefore(window.end())
                || transition.getInstant().isBefore(window.start())) {
            return null;
        }
        int at = (int) Duration.between(window.start(), transition.getInstant()).toMinutes();
        int shift = (int) Math.abs(transition.getDuration().toMinutes());
        return new DstChange(transition.isGap() ? "GAP" : "OVERLAP", at, shift);
    }

    private static String offset(ZoneOffset offset) {
        int total = offset.getTotalSeconds();
        int abs = Math.abs(total) / 60;
        return String.format("%s%02d:%02d", total < 0 ? "-" : "+", abs / 60, abs % 60);
    }

    // ---- interval helpers ------------------------------------------------------------------------------------

    static TimeInterval intersect(TimeInterval a, TimeInterval b) {
        Instant start = a.start().isAfter(b.start()) ? a.start() : b.start();
        Instant end = a.end().isBefore(b.end()) ? a.end() : b.end();
        return start.isBefore(end) ? new TimeInterval(start, end) : null;
    }

    static List<TimeInterval> clip(List<TimeInterval> intervals, TimeInterval window) {
        List<TimeInterval> out = new ArrayList<>();
        for (TimeInterval interval : intervals) {
            TimeInterval clipped = intersect(interval, window);
            if (clipped != null) {
                out.add(clipped);
            }
        }
        out.sort(java.util.Comparator.comparing(TimeInterval::start));
        return out;
    }

    /** Monday-based ISO weekday number of a date (kept here so tests and callers share one definition). */
    static int isoDay(DayOfWeek day) {
        return day.getValue();
    }
}
