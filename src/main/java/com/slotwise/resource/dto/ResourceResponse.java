package com.slotwise.resource.dto;

import java.time.Instant;
import java.util.UUID;

import com.slotwise.resource.Resource;
import com.slotwise.resource.ResourceStatus;

/**
 * A resource as seen by one caller. {@code canManage} tells the client whether the caller may modify it; it is
 * informational only, every write is authorized again on the server.
 */
public record ResourceResponse(UUID id, UUID organizationId, String name, String description, String category,
        String location, int capacity, String timeZone, ResourceStatus status, Instant createdAt, Instant updatedAt,
        boolean canManage) {

    public static ResourceResponse from(Resource resource, boolean canManage) {
        return new ResourceResponse(resource.getId(), resource.getOrganizationId(), resource.getName(),
                resource.getDescription(), resource.getCategory(), resource.getLocation(), resource.getCapacity(),
                resource.getTimeZone(), resource.getStatus(), resource.getCreatedAt(), resource.getUpdatedAt(),
                canManage);
    }
}
