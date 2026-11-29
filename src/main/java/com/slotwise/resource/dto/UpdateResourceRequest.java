package com.slotwise.resource.dto;

import com.slotwise.resource.ValidTimeZone;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Partial update: a {@code null} field is left unchanged. There is no organization field, so a resource can
 * never be moved to another organization, and no status field (see the dedicated status endpoint).
 * For {@code description} and {@code location}, an empty string clears the value.
 */
public record UpdateResourceRequest(
        @Size(max = 120) @Pattern(regexp = ".*\\S.*", message = "must not be blank") String name,
        @Size(max = 1000) String description,
        @Size(max = 50) @Pattern(regexp = ".*\\S.*", message = "must not be blank") String category,
        @Size(max = 120) String location,
        @Min(1) @Max(100_000) Integer capacity,
        @ValidTimeZone String timeZone) {
}
