package com.slotwise.reservation;

import java.util.UUID;

/**
 * Lets the waitlist module take part in the reservation engine's transactions without the reservation module
 * depending on it. The waitlist module provides the implementation.
 *
 * <p>{@link #settle} is always called <em>inside</em> the caller's transaction and <em>after</em> the resource
 * row has been locked ({@code SELECT ... FOR UPDATE}). That one lock is what serializes booking, cancellation,
 * joining, accepting, declining and expiry for a resource, so an implementation may rely on it.
 */
public interface WaitlistHook {

    /**
     * Brings the resource's queue up to date: releases offers whose time ran out and offers freed time to the
     * earliest eligible waiters. Idempotent. Must run in the caller's transaction (no new transaction).
     */
    void settle(UUID resourceId);

    /**
     * Same as {@link #settle} but in a transaction of its own (it locks the resource itself and commits). Used
     * after a booking attempt that was refused: the refused transaction rolled back, and with it any release of
     * an expired offer it had made, so the cleanup is committed separately.
     */
    void settleInNewTransaction(UUID resourceId);
}
