package com.slotwise.resource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.slotwise.resource.dto.OperatingInterval;

class AvailabilityCalculatorTest {

    private static final ZoneId UTC = ZoneId.of("UTC");
    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    private static final ZoneId NEW_YORK = ZoneId.of("America/New_York");

    private static TimeInterval utc(String from, String to) {
        return new TimeInterval(Instant.parse("2026-06-10T" + from + ":00Z"), Instant.parse("2026-06-10T" + to + ":00Z"));
    }

    private static OperatingInterval hours(String from, String to) {
        return new OperatingInterval(LocalTime.parse(from), LocalTime.parse(to));
    }

    // ---- subtraction ----------------------------------------------------------------------------

    @Test
    void maintenanceInTheMiddleSplitsTheOperatingInterval() {
        List<TimeInterval> free = AvailabilityCalculator.subtract(List.of(utc("09:00", "18:00")),
                List.of(utc("12:00", "13:30")));

        assertThat(free).containsExactly(utc("09:00", "12:00"), utc("13:30", "18:00"));
    }

    @Test
    void maintenanceAtTheEdgesTrimsTheInterval() {
        assertThat(AvailabilityCalculator.subtract(List.of(utc("09:00", "18:00")), List.of(utc("08:00", "10:00"))))
                .containsExactly(utc("10:00", "18:00"));
        assertThat(AvailabilityCalculator.subtract(List.of(utc("09:00", "18:00")), List.of(utc("17:00", "20:00"))))
                .containsExactly(utc("09:00", "17:00"));
    }

    @Test
    void maintenanceCoveringEverythingLeavesNothing() {
        assertThat(AvailabilityCalculator.subtract(List.of(utc("09:00", "18:00")), List.of(utc("00:00", "23:00")))).isEmpty();
        assertThat(AvailabilityCalculator.subtract(List.of(utc("09:00", "18:00")), List.of(utc("09:00", "18:00")))).isEmpty();
    }

    @Test
    void touchingMaintenanceDoesNotRemoveAnything() {
        // Half-open intervals: [06:00, 09:00) and [18:00, 20:00) do not intersect [09:00, 18:00).
        assertThat(AvailabilityCalculator.subtract(List.of(utc("09:00", "18:00")),
                List.of(utc("06:00", "09:00"), utc("18:00", "20:00")))).containsExactly(utc("09:00", "18:00"));
    }

    @Test
    void severalAndOverlappingBlockersAreHandledAcrossSeveralIntervals() {
        List<TimeInterval> free = AvailabilityCalculator.subtract(
                List.of(utc("13:00", "18:00"), utc("08:00", "12:00")),
                List.of(utc("10:00", "10:30"), utc("10:15", "11:00"), utc("14:00", "15:00")));

        assertThat(free).containsExactly(utc("08:00", "10:00"), utc("11:00", "12:00"), utc("13:00", "14:00"),
                utc("15:00", "18:00"));
    }

    @Test
    void noBlockersLeavesTheOperatingIntervalsUntouched() {
        assertThat(AvailabilityCalculator.subtract(List.of(utc("09:00", "18:00")), List.of()))
                .containsExactly(utc("09:00", "18:00"));
    }

    @Test
    void intervalsMustHavePositiveLength() {
        assertThatThrownBy(() -> utc("10:00", "10:00")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> utc("11:00", "10:00")).isInstanceOf(IllegalArgumentException.class);
    }

    // ---- time zones -----------------------------------------------------------------------------

    @Test
    void sameLocalHoursMapToDifferentInstantsInDifferentZones() {
        LocalDate day = LocalDate.of(2026, 6, 10);

        TimeInterval utc = AvailabilityCalculator.operatingIntervals(day, UTC, List.of(hours("09:00", "18:00"))).get(0);
        TimeInterval berlin = AvailabilityCalculator.operatingIntervals(day, BERLIN, List.of(hours("09:00", "18:00"))).get(0);
        TimeInterval newYork = AvailabilityCalculator.operatingIntervals(day, NEW_YORK, List.of(hours("09:00", "18:00"))).get(0);

        assertThat(utc.start()).isEqualTo(Instant.parse("2026-06-10T09:00:00Z"));
        assertThat(berlin.start()).isEqualTo(Instant.parse("2026-06-10T07:00:00Z")); // CEST = UTC+2
        assertThat(newYork.start()).isEqualTo(Instant.parse("2026-06-10T13:00:00Z")); // EDT = UTC-4
    }

    @Test
    void maintenanceGivenInUtcIsSubtractedAtTheCorrectLocalTime() {
        LocalDate day = LocalDate.of(2026, 6, 10);
        List<TimeInterval> operating = AvailabilityCalculator.operatingIntervals(day, BERLIN, List.of(hours("09:00", "18:00")));

        // 10:00Z-11:30Z is 12:00-13:30 in Berlin in June.
        List<TimeInterval> free = AvailabilityCalculator.subtract(operating, List.of(utc("10:00", "11:30")));

        assertThat(free).extracting(i -> i.start().atZone(BERLIN).toLocalTime(), i -> i.end().atZone(BERLIN).toLocalTime())
                .containsExactly(org.assertj.core.groups.Tuple.tuple(LocalTime.of(9, 0), LocalTime.of(12, 0)),
                        org.assertj.core.groups.Tuple.tuple(LocalTime.of(13, 30), LocalTime.of(18, 0)));
    }

    @Test
    void dayWindowFollowsTheLocalCalendarDay() {
        TimeInterval berlin = AvailabilityCalculator.dayWindow(LocalDate.of(2026, 6, 10), BERLIN);

        assertThat(berlin.start()).isEqualTo(Instant.parse("2026-06-09T22:00:00Z"));
        assertThat(berlin.end()).isEqualTo(Instant.parse("2026-06-10T22:00:00Z"));
    }

    // ---- daylight saving ------------------------------------------------------------------------

    @Test
    void theSameLocalHoursStayTheSameLocalHoursAcrossTheSpringForwardChange() {
        // Berlin clocks jump from 02:00 to 03:00 on Sunday 2026-03-29.
        Instant saturdayOpening = AvailabilityCalculator
                .operatingIntervals(LocalDate.of(2026, 3, 28), BERLIN, List.of(hours("09:00", "18:00"))).get(0).start();
        Instant sundayOpening = AvailabilityCalculator
                .operatingIntervals(LocalDate.of(2026, 3, 29), BERLIN, List.of(hours("09:00", "18:00"))).get(0).start();

        assertThat(saturdayOpening).isEqualTo(Instant.parse("2026-03-28T08:00:00Z")); // CET, UTC+1
        assertThat(sundayOpening).isEqualTo(Instant.parse("2026-03-29T07:00:00Z")); // CEST, UTC+2
    }

    @Test
    void aSpringForwardDayIsOneRealHourShorter() {
        TimeInterval interval = AvailabilityCalculator
                .operatingIntervals(LocalDate.of(2026, 3, 29), BERLIN, List.of(hours("01:00", "04:00"))).get(0);

        assertThat(Duration.between(interval.start(), interval.end())).isEqualTo(Duration.ofHours(2));
    }

    @Test
    void anOpeningTimeInsideTheSpringGapMovesForwardByTheGapLength() {
        // 02:30 does not exist on 2026-03-29 in Berlin; it becomes 03:30 CEST (01:30Z).
        TimeInterval interval = AvailabilityCalculator
                .operatingIntervals(LocalDate.of(2026, 3, 29), BERLIN, List.of(hours("02:30", "05:00"))).get(0);

        assertThat(interval.start()).isEqualTo(Instant.parse("2026-03-29T01:30:00Z"));
        assertThat(interval.start().atZone(BERLIN).toLocalTime()).isEqualTo(LocalTime.of(3, 30));
    }

    @Test
    void anIntervalLyingWhollyInsideTheGapIsShiftedForwardAndKeepsItsLength() {
        // 02:15-02:45 does not exist on that date; both ends move forward by one hour and stay ordered, so the
        // interval survives as 03:15-03:45 with its original 30 minutes.
        List<TimeInterval> result = AvailabilityCalculator
                .operatingIntervals(LocalDate.of(2026, 3, 29), BERLIN, List.of(hours("02:15", "02:45")));

        assertThat(result).hasSize(1);
        assertThat(Duration.between(result.get(0).start(), result.get(0).end())).isEqualTo(Duration.ofMinutes(30));
    }

    @Test
    void anAutumnOverlapDayIsOneRealHourLonger() {
        // Berlin clocks go back from 03:00 to 02:00 on Sunday 2026-10-25.
        TimeInterval interval = AvailabilityCalculator
                .operatingIntervals(LocalDate.of(2026, 10, 25), BERLIN, List.of(hours("01:00", "04:00"))).get(0);

        assertThat(Duration.between(interval.start(), interval.end())).isEqualTo(Duration.ofHours(4));
    }

    @Test
    void anAmbiguousLocalTimeResolvesToTheFirstOccurrence() {
        // 02:30 occurs twice on 2026-10-25 in Berlin: 00:30Z (CEST) and 01:30Z (CET). The first one is used.
        assertThat(AvailabilityCalculator.resolve(LocalDate.of(2026, 10, 25), LocalTime.of(2, 30), BERLIN))
                .isEqualTo(Instant.parse("2026-10-25T00:30:00Z"));
    }

    @Test
    void theDayWindowOfADstDayIsNot24Hours() {
        assertThat(Duration.between(AvailabilityCalculator.dayWindow(LocalDate.of(2026, 3, 29), BERLIN).start(),
                AvailabilityCalculator.dayWindow(LocalDate.of(2026, 3, 29), BERLIN).end())).isEqualTo(Duration.ofHours(23));
        assertThat(Duration.between(AvailabilityCalculator.dayWindow(LocalDate.of(2026, 10, 25), BERLIN).start(),
                AvailabilityCalculator.dayWindow(LocalDate.of(2026, 10, 25), BERLIN).end())).isEqualTo(Duration.ofHours(25));
    }
}
