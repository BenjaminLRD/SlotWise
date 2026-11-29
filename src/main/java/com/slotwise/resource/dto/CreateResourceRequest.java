package com.slotwise.resource.dto;

import com.slotwise.resource.ValidTimeZone;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * The organization comes from the URL path and is authorized server-side; it is deliberately not a field here.
 * A new resource is ACTIVE and has no operating hours (closed every day) until a schedule is set.
 */
public record CreateResourceRequest(
        @NotBlank @Size(max = 120) String name,
        @Size(max = 1000) String description,
        @NotBlank @Size(max = 50) String category,
        @Size(max = 120) String location,
        @NotNull @Min(1) @Max(100_000) Integer capacity,
        @NotBlank @ValidTimeZone String timeZone) {
}
