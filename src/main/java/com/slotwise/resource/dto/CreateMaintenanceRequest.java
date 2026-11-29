package com.slotwise.resource.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * {@code start} and {@code end} are ISO-8601 date-times. With an offset ({@code 2026-03-10T12:00:00+01:00}
 * or {@code ...Z}) they are exact instants. Without one ({@code 2026-03-10T12:00}) they are local times in the
 * resource's time zone; a local time that does not exist (daylight-saving gap) is rejected, and an ambiguous
 * one (autumn overlap) means the earlier of the two occurrences. The interval is half-open: {@code [start, end)}.
 */
public record CreateMaintenanceRequest(
        @NotBlank @Size(max = 40) String start,
        @NotBlank @Size(max = 40) String end,
        @NotBlank @Size(max = 500) String reason) {
}
