package com.slotwise.resource;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.slotwise.resource.CalendarBuilder.Maintenance;
import com.slotwise.resource.dto.CalendarResponse.Day;
import com.slotwise.resource.dto.OperatingInterval;

/** Calendar arithmetic without Spring or a database: days, clipping, DST and wall-clock versus elapsed minutes. */
class CalendarBuilderTest {

    private static final ZoneId NEW_YORK = ZoneId.of("America/New_York");
    private static final ZoneId UTC = ZoneId.of("UTC");
    private static final ZoneId TOKYO = ZoneId.of("Asia/Tokyo");

    private static OperatingInterval hours(String from, String to) {
        return new OperatingInterval(LocalTime.parse(from), LocalTime.parse(to));
    }

    private static Map<Integer, List<OperatingInterval>> everyDay(OperatingInterval... intervals) {
        Map<Integer, List<OperatingInterval>> schedule = new java.util.HashMap<>();
        for (int day = 1; day <= 7; day++) {
            schedule.put(day, List.of(intervals));
        }
        return schedule;
    }

    private static TimeInterval span(String start, String end) {
        return new TimeInterval(Instant.parse(start), Instant.parse(end));
    }

    private static List<Day> build(LocalDate from, int days, ZoneId zone, Map<Integer, List<OperatingInterval>> schedule,
            List<Maintenance> maintenance, List<TimeInterval> reserved, boolean bookable) {
        return CalendarBuilder.build(from, days, zone, schedule, maintenance, reserved, bookable);
    }

    @Test
    void aWeekHasOneDayPerDateWithRealWeekdaysAndTwentyFourHourDaysInUtc() {
        List<Day> days = build(LocalDate.of(2030, 3, 4), 7, UTC, everyDay(hours("09:00", "17:00")), List.of(), List.of(), true);

        assertThat(days).hasSize(7);
        assertThat(days.get(0).dayOfWeek().name()).isEqualTo("MONDAY");
        assertThat(days.get(6).date()).isEqualTo(LocalDate.of(2030, 3, 10));
        assertThat(days).allSatisfy(d -> {
            assertThat(d.lengthMinutes()).isEqualTo(1440);
            assertThat(d.dstChange()).isNull();
            assertThat(d.operating()).hasSize(1);
            assertThat(d.operating().get(0).startMinute()).isEqualTo(540);
            assertThat(d.operating().get(0).endMinute()).isEqualTo(1020);
            assertThat(d.available()).isEqualTo(d.operating());
        });
    }

    @Test
    void closedDaysAndMissingSchedulesHaveNoOperatingTime() {
        Map<Integer, List<OperatingInterval>> mondayOnly = Map.of(1, List.of(hours("09:00", "12:00")));
        List<Day> days = build(LocalDate.of(2030, 3, 4), 3, UTC, mondayOnly, List.of(), List.of(), true);
        assertThat(days.get(0).closed()).isFalse();
        assertThat(days.get(1).closed()).isTrue();
        assertThat(days.get(1).available()).isEmpty();

        List<Day> none = build(LocalDate.of(2030, 3, 4), 7, UTC, Map.of(), List.of(), List.of(), true);
        assertThat(none).allSatisfy(d -> assertThat(d.closed()).isTrue());
    }

    @Test
    void severalIntervalsOnOneDayStayDistinct() {
        List<Day> days = build(LocalDate.of(2030, 3, 4), 1, UTC, everyDay(hours("08:00", "12:00"), hours("13:00", "18:00")),
                List.of(), List.of(), true);
        assertThat(days.get(0).operating()).extracting(s -> s.startMinute() + "-" + s.endMinute())
                .containsExactly("480-720", "780-1080");
    }

    @Test
    void reservationsAndMaintenanceAreSubtractedAndShownSeparately() {
        List<Day> days = build(LocalDate.of(2030, 3, 4), 1, UTC, everyDay(hours("08:00", "18:00")),
                List.of(new Maintenance(span("2030-03-04T09:00:00Z", "2030-03-04T10:00:00Z"), "Repairs")),
                List.of(span("2030-03-04T12:00:00Z", "2030-03-04T13:30:00Z")), true);

        Day day = days.get(0);
        assertThat(day.maintenance()).hasSize(1);
        assertThat(day.maintenance().get(0).reason()).isEqualTo("Repairs");
        assertThat(day.reserved()).extracting(s -> s.startMinute() + "-" + s.endMinute()).containsExactly("720-810");
        assertThat(day.available()).extracting(s -> s.startMinute() + "-" + s.endMinute())
                .containsExactly("480-540", "600-720", "810-1080");
    }

    @Test
    void maintenancePartlyOutsideOpeningHoursOnlyRemovesTheOverlap() {
        List<Day> days = build(LocalDate.of(2030, 3, 4), 1, UTC, everyDay(hours("09:00", "17:00")),
                List.of(new Maintenance(span("2030-03-04T07:00:00Z", "2030-03-04T10:00:00Z"), null)), List.of(), true);
        assertThat(days.get(0).available()).extracting(s -> s.startMinute() + "-" + s.endMinute()).containsExactly("600-1020");
        assertThat(days.get(0).maintenance().get(0).startMinute()).isEqualTo(420);
    }

    @Test
    void maintenanceCrossingMidnightIsClippedToEachDay() {
        List<Day> days = build(LocalDate.of(2030, 3, 4), 2, UTC, everyDay(hours("08:00", "20:00")),
                List.of(new Maintenance(span("2030-03-04T18:00:00Z", "2030-03-05T09:00:00Z"), "Overnight")), List.of(), true);

        assertThat(days.get(0).maintenance().get(0).startMinute()).isEqualTo(1080);
        assertThat(days.get(0).maintenance().get(0).endMinute()).as("the first day ends at midnight").isEqualTo(1440);
        assertThat(days.get(1).maintenance().get(0).startMinute()).isZero();
        assertThat(days.get(1).maintenance().get(0).endMinute()).isEqualTo(540);
        assertThat(days.get(0).available()).hasSize(1).first().extracting(s -> s.endMinute()).isEqualTo(1080);
        assertThat(days.get(1).available()).hasSize(1).first().extracting(s -> s.startMinute()).isEqualTo(540);
    }

    @Test
    void aReservationPartlyInADayOnlyOccupiesThatPart() {
        List<Day> days = build(LocalDate.of(2030, 3, 4), 2, UTC, everyDay(hours("00:00", "23:59")), List.of(),
                List.of(span("2030-03-04T23:00:00Z", "2030-03-05T01:00:00Z")), true);
        assertThat(days.get(0).reserved().get(0).endMinute()).isEqualTo(1440);
        assertThat(days.get(1).reserved().get(0).startMinute()).isZero();
        assertThat(days.get(1).reserved().get(0).endMinute()).isEqualTo(60);
    }

    @Test
    void aResourceThatIsNotOpenForBookingOffersNothingButStillShowsItsHours() {
        List<Day> days = build(LocalDate.of(2030, 3, 4), 1, UTC, everyDay(hours("09:00", "17:00")), List.of(), List.of(), false);
        assertThat(days.get(0).operating()).hasSize(1);
        assertThat(days.get(0).available()).isEmpty();
    }

    // ---- time zones and daylight saving --------------------------------------------------------------------

    @Test
    void aDayIsPlacedOnTheResourcesOwnClock() {
        // Monday 2030-03-04 in Tokyo starts at 15:00Z on Sunday
        Day day = build(LocalDate.of(2030, 3, 4), 1, TOKYO, everyDay(hours("09:00", "18:00")), List.of(), List.of(), true).get(0);
        assertThat(day.startsAt()).isEqualTo(Instant.parse("2030-03-03T15:00:00Z"));
        assertThat(day.operating().get(0).startsAt()).isEqualTo(Instant.parse("2030-03-04T00:00:00Z"));
        assertThat(day.operating().get(0).startMinute()).isEqualTo(540);
        assertThat(day.startOffset()).isEqualTo("+09:00");
    }

    @Test
    void theSpringForwardDayIsTwentyThreeHoursLongWithAGap() {
        // New York, Sunday 2027-03-14: 02:00 jumps to 03:00 (07:00Z)
        List<Day> days = build(LocalDate.of(2027, 3, 14), 1, NEW_YORK, everyDay(hours("00:00", "06:00")), List.of(), List.of(), true);
        Day day = days.get(0);

        assertThat(day.lengthMinutes()).isEqualTo(23 * 60);
        assertThat(day.startOffset()).isEqualTo("-05:00");
        assertThat(day.endOffset()).isEqualTo("-04:00");
        assertThat(day.dstChange().type()).isEqualTo("GAP");
        assertThat(day.dstChange().atOffset()).as("the change happens after 120 elapsed minutes").isEqualTo(120);
        assertThat(day.dstChange().shiftMinutes()).isEqualTo(60);
        var open = day.operating().get(0);
        assertThat(open.startMinute()).isZero();
        assertThat(open.endMinute()).as("06:00 on the wall clock").isEqualTo(360);
        assertThat(open.endOffset()).as("only five hours of real time").isEqualTo(300);
    }

    @Test
    void theFallBackDayIsTwentyFiveHoursLongWithARepeatedHour() {
        // New York, Sunday 2027-11-07: 02:00 falls back to 01:00 (06:00Z)
        Day day = build(LocalDate.of(2027, 11, 7), 1, NEW_YORK, everyDay(hours("00:00", "06:00")), List.of(), List.of(), true).get(0);

        assertThat(day.lengthMinutes()).isEqualTo(25 * 60);
        assertThat(day.startOffset()).isEqualTo("-04:00");
        assertThat(day.endOffset()).isEqualTo("-05:00");
        assertThat(day.dstChange().type()).isEqualTo("OVERLAP");
        assertThat(day.dstChange().atOffset()).as("the change happens after 120 elapsed minutes").isEqualTo(120);
        assertThat(day.dstChange().shiftMinutes()).isEqualTo(60);
        assertThat(day.operating().get(0).endMinute()).isEqualTo(360);
        assertThat(day.operating().get(0).endOffset()).as("seven hours of real time").isEqualTo(420);
    }

    @Test
    void aReservationAcrossTheRepeatedHourKeepsItsExactInstantsAndElapsedLength() {
        // 00:30 EDT to 01:30 EST (second pass): 2 elapsed hours although the wall clock moved by one
        Day day = build(LocalDate.of(2027, 11, 7), 1, NEW_YORK, everyDay(hours("00:00", "06:00")), List.of(),
                List.of(span("2027-11-07T04:30:00Z", "2027-11-07T06:30:00Z")), true).get(0);

        var booked = day.reserved().get(0);
        assertThat(booked.endOffset() - booked.startOffset()).isEqualTo(120);
        assertThat(booked.startMinute()).isEqualTo(30);
        assertThat(booked.endMinute()).isEqualTo(90);
    }

    @Test
    void ordinaryDaysAroundATransitionAreNotMarked() {
        List<Day> days = build(LocalDate.of(2027, 3, 12), 5, NEW_YORK, everyDay(hours("08:00", "18:00")), List.of(), List.of(), true);
        assertThat(days).extracting(d -> d.dstChange() == null ? "-" : d.dstChange().type()).containsExactly("-", "-", "GAP", "-", "-");
        assertThat(days).extracting(Day::lengthMinutes).containsExactly(1440, 1440, 1380, 1440, 1440);
    }

    @Test
    void weeksAcrossMonthAndYearBoundariesKeepConsecutiveDates() {
        List<Day> days = build(LocalDate.of(2030, 12, 29), 7, UTC, everyDay(hours("09:00", "10:00")), List.of(), List.of(), true);
        assertThat(days).extracting(d -> d.date().toString()).containsExactly("2030-12-29", "2030-12-30", "2030-12-31",
                "2031-01-01", "2031-01-02", "2031-01-03", "2031-01-04");
        assertThat(days.get(3).dayOfWeek().name()).isEqualTo("WEDNESDAY");
    }

    @Test
    void wallAndElapsedMinutesRoundSecondsTheSafeWay() {
        TimeInterval window = new TimeInterval(Instant.parse("2030-03-04T00:00:00Z"), Instant.parse("2030-03-05T00:00:00Z"));
        Instant partial = Instant.parse("2030-03-04T10:00:30Z");
        assertThat(CalendarBuilder.wallMinute(partial, UTC, window, false)).isEqualTo(600);
        assertThat(CalendarBuilder.wallMinute(partial, UTC, window, true)).as("an end rounds up").isEqualTo(601);
        assertThat(CalendarBuilder.elapsed(window.start(), partial, false)).isEqualTo(600);
        assertThat(CalendarBuilder.elapsed(window.start(), partial, true)).isEqualTo(601);
        assertThat(CalendarBuilder.wallMinute(window.end(), UTC, window, true)).isEqualTo(1440);
    }
}
