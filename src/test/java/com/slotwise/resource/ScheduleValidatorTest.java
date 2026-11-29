package com.slotwise.resource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.slotwise.common.exception.BusinessRuleException;
import com.slotwise.resource.dto.DaySchedule;
import com.slotwise.resource.dto.OperatingInterval;

class ScheduleValidatorTest {

    private static OperatingInterval hours(String from, String to) {
        return new OperatingInterval(LocalTime.parse(from), LocalTime.parse(to));
    }

    private static DaySchedule open(DayOfWeek day, OperatingInterval... intervals) {
        return new DaySchedule(day, false, List.of(intervals));
    }

    private static DaySchedule closed(DayOfWeek day) {
        return new DaySchedule(day, true, List.of());
    }

    @Test
    void acceptsTheExampleWeekAndTreatsClosedAndMissingDaysAsClosed() {
        List<DaySchedule> week = List.of(
                open(DayOfWeek.MONDAY, hours("09:00", "18:00")),
                open(DayOfWeek.TUESDAY, hours("09:00", "18:00")),
                open(DayOfWeek.SATURDAY, hours("10:00", "14:00")),
                closed(DayOfWeek.SUNDAY));

        Map<DayOfWeek, List<OperatingInterval>> result = ScheduleValidator.validate(week);

        assertThat(result).containsOnlyKeys(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.SATURDAY);
        assertThat(result.get(DayOfWeek.SATURDAY)).containsExactly(hours("10:00", "14:00"));
    }

    @Test
    void supportsSeveralIntervalsPerDayAndReturnsThemSorted() {
        Map<DayOfWeek, List<OperatingInterval>> result = ScheduleValidator.validate(List.of(
                open(DayOfWeek.MONDAY, hours("13:00", "18:00"), hours("08:00", "12:00"))));

        assertThat(result.get(DayOfWeek.MONDAY)).containsExactly(hours("08:00", "12:00"), hours("13:00", "18:00"));
    }

    @Test
    void adjacentIntervalsAreAllowed() {
        assertThat(ScheduleValidator.validate(List.of(
                open(DayOfWeek.MONDAY, hours("09:00", "12:00"), hours("12:00", "18:00"))))).hasSize(1);
    }

    @Test
    void overlappingIntervalsOnTheSameDayAreRejected() {
        assertThatThrownBy(() -> ScheduleValidator.validate(List.of(
                open(DayOfWeek.MONDAY, hours("09:00", "13:00"), hours("12:59", "18:00")))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("Monday").hasMessageContaining("overlap");
    }

    @Test
    void identicalIntervalsCountAsOverlapping() {
        assertThatThrownBy(() -> ScheduleValidator.validate(List.of(
                open(DayOfWeek.FRIDAY, hours("09:00", "10:00"), hours("09:00", "10:00")))))
                .isInstanceOf(BusinessRuleException.class);
    }

    @Test
    void sameClockTimesOnDifferentDaysDoNotConflict() {
        assertThat(ScheduleValidator.validate(List.of(
                open(DayOfWeek.MONDAY, hours("09:00", "18:00")),
                open(DayOfWeek.TUESDAY, hours("09:00", "18:00"))))).hasSize(2);
    }

    @Test
    void startMustBeEarlierThanEnd() {
        assertThatThrownBy(() -> ScheduleValidator.validate(List.of(open(DayOfWeek.MONDAY, hours("18:00", "09:00")))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("earlier");
        assertThatThrownBy(() -> ScheduleValidator.validate(List.of(open(DayOfWeek.MONDAY, hours("09:00", "09:00")))))
                .isInstanceOf(BusinessRuleException.class);
    }

    @Test
    void overnightIntervalsAreNotSupported() {
        assertThatThrownBy(() -> ScheduleValidator.validate(List.of(open(DayOfWeek.SATURDAY, hours("22:00", "02:00")))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("overnight");
    }

    @Test
    void closingTimeCannotPassTheLastMinuteOfTheDay() {
        assertThat(ScheduleValidator.validate(List.of(open(DayOfWeek.MONDAY, hours("00:00", "23:59"))))).hasSize(1);
        assertThatThrownBy(() -> ScheduleValidator.validate(List.of(
                open(DayOfWeek.MONDAY, new OperatingInterval(LocalTime.of(9, 0), LocalTime.of(23, 59, 30))))))
                .isInstanceOf(BusinessRuleException.class);
    }

    @Test
    void timesMustBeWholeMinutes() {
        assertThatThrownBy(() -> ScheduleValidator.validate(List.of(
                open(DayOfWeek.MONDAY, new OperatingInterval(LocalTime.of(9, 0, 15), LocalTime.of(10, 0))))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("whole minutes");
    }

    @Test
    void aDayCannotBeDefinedTwice() {
        assertThatThrownBy(() -> ScheduleValidator.validate(List.of(
                open(DayOfWeek.MONDAY, hours("09:00", "10:00")), closed(DayOfWeek.MONDAY))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("more than once");
    }

    @Test
    void aClosedDayMustNotHaveIntervalsAndAnOpenDayMustHaveSome() {
        assertThatThrownBy(() -> ScheduleValidator.validate(List.of(
                new DaySchedule(DayOfWeek.SUNDAY, true, List.of(hours("09:00", "10:00"))))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("closed");
        assertThatThrownBy(() -> ScheduleValidator.validate(List.of(new DaySchedule(DayOfWeek.SUNDAY, false, List.of()))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("no opening intervals");
    }
}
