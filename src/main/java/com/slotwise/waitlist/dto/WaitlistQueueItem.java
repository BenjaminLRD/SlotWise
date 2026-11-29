package com.slotwise.waitlist.dto;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.UUID;

import com.slotwise.waitlist.CloseReason;
import com.slotwise.waitlist.WaitlistStatus;

/**
 * One line of a resource's queue as managers and administrators see it. It identifies <em>no person</em>: no user
 * id, name or email. Managers need the order, the requested times and the state to run the resource, not who is
 * waiting. {@code order} is the 1-based rank in the listing (earliest request first).
 */
public record WaitlistQueueItem(UUID id, int order, Instant startsAt, Instant endsAt, LocalDateTime startsAtLocal,
        LocalDateTime endsAtLocal, WaitlistStatus status, Instant offerExpiresAt, Instant createdAt,
        CloseReason closeReason, boolean simulated, String displayStatus) {
}
