package com.slotwise.waitlist.dto;

import com.slotwise.reservation.dto.ReservationResponse;

/** {@code replayed} is true when the offer had already been accepted and the same reservation is returned. */
public record AcceptResult(ReservationResponse reservation, boolean replayed) {
}
