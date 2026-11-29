package com.slotwise.resource.dto;

import java.time.DayOfWeek;
import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * One weekday of a weekly schedule, used both in requests and responses. A closed day is stated explicitly:
 * {@code closed = true} with no intervals. An open day must list at least one interval.
 */
public record DaySchedule(
        @NotNull DayOfWeek dayOfWeek,
        boolean closed,
        @Size(max = 10) List<@NotNull @Valid OperatingInterval> intervals) {

    public DaySchedule {
        intervals = intervals == null ? List.of() : List.copyOf(intervals);
    }
}
