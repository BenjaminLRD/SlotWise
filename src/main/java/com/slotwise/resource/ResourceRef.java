package com.slotwise.resource;

import java.util.UUID;

/** The minimum needed to authorize access to a resource: which organization owns it, and its status. */
public record ResourceRef(UUID organizationId, ResourceStatus status) {
}
