package com.slotwise.resource;

import java.util.UUID;

import org.springframework.stereotype.Component;

import com.slotwise.common.exception.NotFoundException;

/**
 * Package-private helper that loads a resource for the other services in this module. It performs no
 * authorization of its own beyond hiding INACTIVE resources from non-managers; callers have already passed an
 * {@code @PreAuthorize} membership check.
 */
@Component
class ResourceLoader {

    private final ResourceRepository resources;
    private final ResourceAccess access;

    ResourceLoader(ResourceRepository resources, ResourceAccess access) {
        this.resources = resources;
        this.access = access;
    }

    /** INACTIVE resources are reported as not found to everyone who does not manage them. */
    Resource requireVisible(UUID resourceId) {
        Resource resource = resources.findById(resourceId).orElseThrow(ResourceLoader::notFound);
        if (resource.getStatus() == ResourceStatus.INACTIVE && !access.canManage(resourceId)) {
            throw notFound();
        }
        return resource;
    }

    Resource require(UUID resourceId) {
        return resources.findById(resourceId).orElseThrow(ResourceLoader::notFound);
    }

    /** Takes a row lock; use inside a transaction before changing a resource's schedule or maintenance. */
    Resource requireForUpdate(UUID resourceId) {
        return resources.findByIdForUpdate(resourceId).orElseThrow(ResourceLoader::notFound);
    }

    static NotFoundException notFound() {
        return new NotFoundException("Resource not found.");
    }
}
