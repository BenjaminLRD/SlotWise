package com.slotwise.reservation.dto;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.UUID;

import com.slotwise.reservation.ReservationStatus;

/**
 * A reservation. {@code userName} is the only personal detail about the booker (no email); {@code canCancel} is
 * informational for the current viewer, the server re-checks on every cancellation. A reservation with status
 * {@code OFFERED} is a temporary waitlist hold that expires at {@code offerExpiresAt} unless accepted.
 *
 * <p>{@code status} is the stored status and drives conflict protection; it is never altered. {@code simulated} is true when
 * the resource is a simulated facility (a hostel guest room, derived from the resource's category on the server) and
 * {@code displayStatus} is the label to show people: the same as {@code status} for ordinary resources, "SIMULATED REQUEST"
 * for a simulated facility's confirmed reservation.
 */
public record ReservationResponse(UUID id, UUID organizationId, UUID resourceId, String resourceName, String timeZone,
        UUID userId, String userName, Instant startsAt, Instant endsAt, LocalDateTime startsAtLocal,
        LocalDateTime endsAtLocal, ReservationStatus status, Instant cancelledAt, String cancellationReason,
        Instant createdAt, boolean canCancel, Instant offerExpiresAt, boolean simulated, String displayStatus) {
}
