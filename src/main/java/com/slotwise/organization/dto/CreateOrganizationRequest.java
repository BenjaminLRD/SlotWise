package com.slotwise.organization.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record CreateOrganizationRequest(
        @NotBlank @Size(max = 120) String name,
        @NotBlank @Size(min = 3, max = 63)
        @Pattern(regexp = "^[a-z0-9]+(-[a-z0-9]+)*$",
                message = "must use lower-case letters, digits and single hyphens (e.g. north-campus-labs)") String slug,
        @Size(max = 1000) String description) {
}
