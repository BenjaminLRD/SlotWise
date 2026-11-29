package com.slotwise.reservation;

/** Which slice of reservation history to list. */
public enum ReservationView {
    /** Confirmed and not yet ended, soonest first. */
    UPCOMING,
    /** Confirmed and already ended, latest first. */
    PAST,
    /** Cancelled, latest first. */
    CANCELLED,
    /** Everything, latest first. */
    ALL
}
