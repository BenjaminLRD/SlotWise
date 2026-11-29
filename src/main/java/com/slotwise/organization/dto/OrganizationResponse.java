package com.slotwise.organization.dto;

import java.time.Instant;
import java.util.UUID;

import com.slotwise.organization.Organization;
import com.slotwise.organization.OrganizationStatus;
import com.slotwise.organization.Role;

/**
 * An organization as seen by one of its members; {@code myRole} is the caller's own role. {@code timeZone} is the
 * IANA zone of the organization's campus (default {@code UTC}); it is additive to the earlier response shape.
 */
public record OrganizationResponse(UUID id, String name, String slug, String description,
        OrganizationStatus status, Instant createdAt, Role myRole, String timeZone) {

    public static OrganizationResponse from(Organization organization, Role myRole) {
        return new OrganizationResponse(organization.getId(), organization.getName(), organization.getSlug(),
                organization.getDescription(), organization.getStatus(), organization.getCreatedAt(), myRole,
                organization.getTimeZone());
    }
}
