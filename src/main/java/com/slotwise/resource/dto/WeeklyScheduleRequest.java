package com.slotwise.resource.dto;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Replaces the whole weekly schedule. Weekdays that are not listed become closed. */
public record WeeklyScheduleRequest(@NotNull @Size(max = 7) List<@NotNull @Valid DaySchedule> days) {
}
