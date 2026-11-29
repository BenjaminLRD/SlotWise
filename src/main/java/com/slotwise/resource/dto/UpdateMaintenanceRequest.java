package com.slotwise.resource.dto;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Partial update; {@code null} fields are unchanged. Time formats as in {@link CreateMaintenanceRequest}. */
public record UpdateMaintenanceRequest(
        @Size(max = 40) String start,
        @Size(max = 40) String end,
        @Size(max = 500) @Pattern(regexp = ".*\\S.*", message = "must not be blank") String reason) {
}
