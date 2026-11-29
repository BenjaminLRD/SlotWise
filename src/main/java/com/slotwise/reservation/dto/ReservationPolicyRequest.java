package com.slotwise.reservation.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/** Replaces the whole policy. Durations are in minutes. Cross-field rules are checked by the service. */
public record ReservationPolicyRequest(
        @NotNull @Min(1) @Max(1440) Integer minDurationMinutes,
        @NotNull @Min(1) @Max(1440) Integer maxDurationMinutes,
        @NotNull @Min(1) @Max(1440) Integer slotMinutes,
        @NotNull @Min(1) @Max(730) Integer maxAdvanceDays,
        @NotNull @Min(0) @Max(10080) Integer minNoticeMinutes,
        @NotNull @Min(0) @Max(43200) Integer cancellationCutoffMinutes,
        @NotNull @Min(1) @Max(100) Integer maxActivePerUser) {
}
