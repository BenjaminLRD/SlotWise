package com.slotwise.organization.dto;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Partial update: an absent (null) field is left unchanged; an empty description clears it. The slug is
 * immutable because other systems will reference it.
 */
public record UpdateOrganizationRequest(
        @Size(max = 120) @Pattern(regexp = ".*\\S.*", message = "must not be blank") String name,
        @Size(max = 1000) String description) {
}
