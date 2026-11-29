package com.slotwise.waitlist.dto;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.UUID;

import com.slotwise.waitlist.CloseReason;
import com.slotwise.waitlist.WaitlistStatus;

/**
 * A waitlist entry as its owner sees it.
 *
 * <p>{@code queuePosition} is only present while WAITING: 1 plus the number of earlier waiting requests for
 * overlapping times at the moment of the read. It is a snapshot, not a promise: people ahead may cancel, expire,
 * or be skipped, and offers go to the earliest <em>eligible</em> request. {@code canAccept} and friends are
 * informational; the server re-checks every action.
 */
public record WaitlistEntryResponse(UUID id, UUID organizationId, UUID resourceId, String resourceName,
        String timeZone, Instant startsAt, Instant endsAt, LocalDateTime startsAtLocal, LocalDateTime endsAtLocal,
        WaitlistStatus status, Integer queuePosition, Instant offeredAt, Instant offerExpiresAt, UUID reservationId,
        Instant closedAt, CloseReason closeReason, String closeDetail, Instant createdAt, boolean canAccept,
        boolean canDecline, boolean canCancel, boolean simulated, String displayStatus) {
}
