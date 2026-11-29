package com.slotwise.resource;

/** Result of checking a requested interval against the schedule and maintenance (not against reservations). */
public enum SlotCheck {
    AVAILABLE,
    /** The interval is not wholly inside one operating interval of its local day. */
    OUTSIDE_OPERATING_HOURS,
    /** The interval overlaps an active maintenance period. */
    OVERLAPS_MAINTENANCE
}
