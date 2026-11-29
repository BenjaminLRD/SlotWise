package com.slotwise.resource;

import java.util.UUID;

/**
 * Optional filters for browsing resources. All of them only narrow the result: what a caller may see is decided
 * on the server from their memberships, never from these values.
 *
 * @param organizationId   restrict to one organization (caller must be an active member, else 403)
 * @param category         exact category, case-insensitive
 * @param location         case-insensitive substring of the location
 * @param minCapacity      minimum capacity
 * @param status           exact status; ordinary users only ever see non-INACTIVE resources regardless
 * @param manageableOnly   only resources the caller may manage (administrator of the organization, or assigned)
 */
public record ResourceSearch(UUID organizationId, String category, String location, Integer minCapacity,
        ResourceStatus status, boolean manageableOnly) {

    public static ResourceSearch inOrganization(UUID organizationId) {
        return new ResourceSearch(organizationId, null, null, null, null, false);
    }
}
