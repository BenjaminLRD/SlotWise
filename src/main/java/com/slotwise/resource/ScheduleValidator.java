package com.slotwise.resource;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.time.format.TextStyle;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.slotwise.common.exception.BusinessRuleException;
import com.slotwise.resource.dto.DaySchedule;
import com.slotwise.resource.dto.OperatingInterval;

/**
 * Pure validation of a weekly schedule request (no Spring, no database), so the rules can be tested directly.
 * The database enforces the same rules as a second line of defence (see migration V3).
 *
 * <p>Rules: each weekday appears at most once; a closed day has no intervals and an open day has at least one;
 * intervals use whole minutes, open strictly before they close, and never run past 23:59 (no overnight
 * intervals); intervals of one day may touch (09:00-12:00 and 12:00-18:00) but never overlap.
 */
public final class ScheduleValidator {

    public static final LocalTime LATEST_CLOSING = LocalTime.of(23, 59);

    private ScheduleValidator() {
    }

    /**
     * @return the open days only, each with its intervals sorted by opening time; days not listed, and days
     *         marked closed, are absent (= closed)
     * @throws BusinessRuleException describing the first problem found
     */
    public static Map<DayOfWeek, List<OperatingInterval>> validate(List<DaySchedule> days) {
        Map<DayOfWeek, List<OperatingInterval>> result = new EnumMap<>(DayOfWeek.class);
        Set<DayOfWeek> seen = EnumSet.noneOf(DayOfWeek.class);
        for (DaySchedule day : days) {
            String name = day.dayOfWeek().getDisplayName(TextStyle.FULL, Locale.ENGLISH);
            if (!seen.add(day.dayOfWeek())) {
                throw new BusinessRuleException(name + " is defined more than once.");
            }
            if (day.closed()) {
                if (!day.intervals().isEmpty()) {
                    throw new BusinessRuleException(name + " is marked closed but has opening intervals.");
                }
                continue;
            }
            if (day.intervals().isEmpty()) {
                throw new BusinessRuleException(name + " is open but has no opening intervals; mark it closed instead.");
            }
            result.put(day.dayOfWeek(), validateIntervals(name, day.intervals()));
        }
        return result;
    }

    private static List<OperatingInterval> validateIntervals(String day, List<OperatingInterval> intervals) {
        for (OperatingInterval interval : intervals) {
            if (interval.opensAt().getSecond() != 0 || interval.opensAt().getNano() != 0
                    || interval.closesAt().getSecond() != 0 || interval.closesAt().getNano() != 0) {
                throw new BusinessRuleException(day + ": times must be whole minutes.");
            }
            if (!interval.opensAt().isBefore(interval.closesAt())) {
                throw new BusinessRuleException(day + ": opening time " + interval.opensAt()
                        + " must be earlier than closing time " + interval.closesAt()
                        + " (overnight intervals are not supported; use two days).");
            }
            if (interval.closesAt().isAfter(LATEST_CLOSING)) {
                throw new BusinessRuleException(day + ": closing time must not be later than " + LATEST_CLOSING + ".");
            }
        }
        List<OperatingInterval> sorted = intervals.stream()
                .sorted(Comparator.comparing(OperatingInterval::opensAt)).toList();
        for (int i = 1; i < sorted.size(); i++) {
            if (sorted.get(i).opensAt().isBefore(sorted.get(i - 1).closesAt())) {
                throw new BusinessRuleException(day + ": intervals " + describe(sorted.get(i - 1)) + " and "
                        + describe(sorted.get(i)) + " overlap.");
            }
        }
        return sorted;
    }

    private static String describe(OperatingInterval interval) {
        return interval.opensAt() + "-" + interval.closesAt();
    }
}
