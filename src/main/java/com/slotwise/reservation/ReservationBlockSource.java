package com.slotwise.reservation;

import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.slotwise.resource.BlockedIntervalSource;
import com.slotwise.resource.TimeInterval;

/** Plugs confirmed reservations and pending waitlist holds into the resource module's availability calculation. */
@Component
class ReservationBlockSource implements BlockedIntervalSource {

    private final ReservationRepository reservations;

    ReservationBlockSource(ReservationRepository reservations) {
        this.reservations = reservations;
    }

    @Override
    public List<TimeInterval> blockedIntervals(UUID resourceId, TimeInterval window) {
        return reservations.findBlockingIntersecting(resourceId, window.start(), window.end()).stream()
                .map(reservation -> new TimeInterval(reservation.getStartsAt(), reservation.getEndsAt())).toList();
    }
}
