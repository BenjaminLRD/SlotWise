package com.slotwise.reservation;

import java.util.UUID;

/** Just enough of a reservation to authorize access to it. */
public record ReservationRef(UUID organizationId, UUID resourceId, UUID userId) {
}
