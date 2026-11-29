package com.slotwise.waitlist;

/**
 * Lifecycle of a waitlist entry.
 *
 * <pre>
 *   WAITING --promotion--> OFFERED --accept--> BOOKED
 *      |                      |
 *      |                      +--decline / user cancel--> CANCELLED
 *      |                      +--offer runs out---------> EXPIRED
 *      |                      +--no longer valid--------> INELIGIBLE
 *      +--user cancel--------------------------------> CANCELLED
 *      +--start time too close / passed--------------> EXPIRED
 *      +--no longer valid (rules, access, resource)--> INELIGIBLE
 * </pre>
 * BOOKED, EXPIRED, CANCELLED and INELIGIBLE are terminal: nothing ever returns to WAITING, and a finished
 * entry is never promoted again. A user who still wants the time joins again, which creates a new entry.
 */
public enum WaitlistStatus {
    WAITING,
    OFFERED,
    BOOKED,
    EXPIRED,
    CANCELLED,
    INELIGIBLE;

    public boolean canTransitionTo(WaitlistStatus target) {
        return switch (this) {
            case WAITING -> target == OFFERED || target == CANCELLED || target == EXPIRED || target == INELIGIBLE;
            case OFFERED -> target == BOOKED || target == CANCELLED || target == EXPIRED || target == INELIGIBLE;
            case BOOKED, EXPIRED, CANCELLED, INELIGIBLE -> false;
        };
    }

    /** Still in play: WAITING or OFFERED. */
    public boolean isActive() {
        return this == WAITING || this == OFFERED;
    }
}
