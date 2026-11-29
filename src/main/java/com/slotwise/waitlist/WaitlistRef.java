package com.slotwise.waitlist;

import java.util.UUID;

/** Just enough of an entry to authorize access and to find the lock to take first. */
public record WaitlistRef(UUID organizationId, UUID resourceId, UUID userId) {
}
