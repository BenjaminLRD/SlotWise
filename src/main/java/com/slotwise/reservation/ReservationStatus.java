package com.slotwise.reservation;

/**
 * <ul>
 *   <li>{@code CONFIRMED}: a firm reservation. Blocks its interval.</li>
 *   <li>{@code OFFERED}: a temporary waitlist hold. Blocks its interval exactly like a confirmed reservation
 *       (the database exclusion constraint covers both), but belongs to an offer that the user must accept
 *       before {@code offerExpiresAt}. It is not a reservation the user can use or cancel as such.</li>
 *   <li>{@code CANCELLED}: released (cancelled, declined or expired hold). Kept as history, blocks nothing.</li>
 * </ul>
 * Transitions: CONFIRMED to CANCELLED; OFFERED to CONFIRMED (acceptance) or to CANCELLED (decline, expiry,
 * withdrawal). CANCELLED is final and nothing returns to OFFERED.
 */
public enum ReservationStatus {
    CONFIRMED,
    OFFERED,
    CANCELLED;

    public boolean canTransitionTo(ReservationStatus target) {
        return switch (this) {
            case CONFIRMED -> target == CANCELLED;
            case OFFERED -> target == CONFIRMED || target == CANCELLED;
            case CANCELLED -> false;
        };
    }

    /** Whether a reservation in this status occupies its interval (mirrors the exclusion constraint's WHERE). */
    public boolean blocks() {
        return this != CANCELLED;
    }
}
