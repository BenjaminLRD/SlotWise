package com.slotwise.reservation.dto;

/** {@code replayed} is true when an idempotent retry returned the reservation created by the first request. */
public record BookingResult(ReservationResponse reservation, boolean replayed) {
}
