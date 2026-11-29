package com.slotwise.reservation;

import com.slotwise.common.exception.ConflictException;

/** The requested time overlaps a confirmed reservation or a pending waitlist offer. HTTP 409. */
class SlotTakenException extends ConflictException {

    SlotTakenException() {
        super(BookingTransaction.SLOT_TAKEN);
    }
}
