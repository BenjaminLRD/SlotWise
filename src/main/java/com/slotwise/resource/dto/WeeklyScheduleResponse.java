package com.slotwise.resource.dto;

import java.util.List;
import java.util.UUID;

/** Always lists all seven days, Monday first. Times are local to {@code timeZone}. */
public record WeeklyScheduleResponse(UUID resourceId, String timeZone, List<DaySchedule> days) {
}
