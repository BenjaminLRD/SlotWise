package com.slotwise.reservation;

import java.time.Instant;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.slotwise.common.exception.ConflictException;
import com.slotwise.common.exception.NotFoundException;
import com.slotwise.reservation.dto.ReservationResponse;

/**
 * The reservation module's API for waitlist offer holds. The waitlist module never writes reservation rows
 * itself: a hold is an ordinary row of the one {@code reservations} table with status OFFERED, so there is a
 * single booking implementation and the exclusion constraint guards holds and bookings alike.
 *
 * <p>Every method must run inside the caller's transaction (MANDATORY) with the resource row already locked.
 * Authorization is the caller's job (the waitlist service checks the offer's owner); nothing here is reachable
 * from a controller.
 */
@Component
public class ReservationHolds {

    /** Prefix of the idempotency key of a hold; ordinary bookings may not use it (see ReservationService). */
    static final String KEY_PREFIX = "waitlist:";

    private final ReservationRepository reservations;
    private final ReservationMapper mapper;
    private final ReservationPolicyRepository policies;

    ReservationHolds(ReservationRepository reservations, ReservationMapper mapper, ReservationPolicyRepository policies) {
        this.reservations = reservations;
        this.mapper = mapper;
        this.policies = policies;
    }

    /** The booking rules that apply to the resource (its policy, or the defaults). */
    @Transactional(propagation = Propagation.MANDATORY)
    public ReservationPolicy.Rules rulesOf(UUID resourceId) {
        return policies.findById(resourceId).map(ReservationPolicy::rules).orElse(ReservationPolicy.DEFAULTS);
    }

    /** Whether CONFIRMED or OFFERED reservations of the resource overlap {@code [start, end)}. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean isOccupied(UUID resourceId, Instant start, Instant end) {
        return reservations.countOverlapping(resourceId, start, end) > 0;
    }

    /** The user's confirmed reservations and pending offers of the resource that have not ended. */
    @Transactional(propagation = Propagation.MANDATORY)
    public long activeCount(UUID resourceId, UUID userId, Instant now) {
        return reservations.countActiveForUser(resourceId, userId, now);
    }

    /**
     * Inserts an OFFERED reservation for the waitlist entry. The database exclusion constraint is the final
     * authority: if the interval is occupied the insert fails and the surrounding transaction rolls back.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID place(UUID organizationId, UUID resourceId, UUID userId, Instant start, Instant end, UUID entryId,
            Instant expiresAt) {
        Reservation hold = Reservation.hold(organizationId, resourceId, userId, start, end, KEY_PREFIX + entryId,
                RequestFingerprint.of(resourceId, start, end), expiresAt);
        return reservations.saveAndFlush(hold).getId();
    }

    /** OFFERED to CONFIRMED. Fails with 409 if the hold is not a pending offer or has expired. */
    @Transactional(propagation = Propagation.MANDATORY)
    public ReservationResponse confirm(UUID reservationId, Instant now) {
        Reservation hold = lock(reservationId);
        hold.confirmOffer(now);
        return mapper.map(reservations.saveAndFlush(hold));
    }

    /** OFFERED to CANCELLED, releasing the interval. Releasing an already released hold does nothing. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void release(UUID reservationId, UUID by, String reason, Instant now) {
        Reservation hold = lock(reservationId);
        if (hold.getStatus() == ReservationStatus.CANCELLED) {
            return;
        }
        if (!hold.isOffered()) {
            throw new ConflictException("The reservation is already confirmed.");
        }
        hold.cancel(by, reason, now);
        reservations.saveAndFlush(hold);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public ReservationResponse view(UUID reservationId) {
        return mapper.map(lock(reservationId));
    }

    private Reservation lock(UUID reservationId) {
        return reservations.findByIdForUpdate(reservationId)
                .orElseThrow(() -> new NotFoundException("Reservation not found."));
    }
}
