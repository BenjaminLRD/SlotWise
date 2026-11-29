package com.slotwise.reservation;

import java.time.Instant;
import java.util.UUID;

/**
 * Optional filters for listing reservations; they only narrow what the caller is already allowed to see.
 *
 * @param view       which slice (default ALL)
 * @param resourceId restrict to one resource
 * @param from       only reservations starting at or after this instant
 * @param to         only reservations starting before this instant
 */
public record ReservationQuery(ReservationView view, UUID resourceId, Instant from, Instant to) {

    public ReservationView viewOrAll() {
        return view == null ? ReservationView.ALL : view;
    }
}
