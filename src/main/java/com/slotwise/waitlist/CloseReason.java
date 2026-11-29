package com.slotwise.waitlist;

/** Why an entry reached a terminal status (kept for history; shown to the entry's owner only). */
public enum CloseReason {
    /** The user cancelled a waiting request or an offer. */
    CANCELLED_BY_USER,
    /** The user declined an offer. */
    DECLINED,
    /** The offer was not accepted in time. */
    OFFER_EXPIRED,
    /** The requested start came too close to (or passed) the booking notice window while waiting. */
    START_PASSED,
    /** The request can no longer be satisfied: rules, schedule, maintenance, access or resource state. */
    NO_LONGER_VALID,
    /** The offer was accepted. */
    ACCEPTED
}
