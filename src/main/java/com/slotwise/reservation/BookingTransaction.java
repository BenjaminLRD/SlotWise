package com.slotwise.reservation;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.slotwise.common.exception.BusinessRuleException;
import com.slotwise.common.exception.ConflictException;
import com.slotwise.common.exception.NotFoundException;
import com.slotwise.organization.OrganizationAccess;
import com.slotwise.reservation.ReservationPolicy.Rules;
import com.slotwise.reservation.dto.BookReservationRequest;
import com.slotwise.reservation.dto.BookingResult;
import com.slotwise.resource.AvailabilityService;
import com.slotwise.resource.Resource;
import com.slotwise.resource.ResourceAccess;
import com.slotwise.resource.ResourceRepository;
import com.slotwise.resource.ResourceStatus;
import com.slotwise.resource.SlotCheck;
import com.slotwise.resource.TimeInterval;
import com.slotwise.resource.ZonedInput;

/**
 * The transactional core of booking. It lives in its own bean so that {@link ReservationService} can wrap it:
 * any database error (including the exclusion-constraint violation) rolls this transaction back completely and
 * only then reaches the caller, which translates it. Nothing here ever continues after a failed statement.
 *
 * <p>Order of work, all in one transaction: lock the resource row (serializes competing bookings of the same
 * resource), look for an earlier request with the same idempotency key, validate status, policy, schedule and
 * maintenance, pre-check overlaps for a friendly message, insert and flush. The pre-check is an optimisation:
 * the exclusion constraint {@code ex_reservations_no_overlap} is what actually guarantees no overlap.
 */
@Component
class BookingTransaction {

    static final String SLOT_TAKEN = "That time is no longer available; it overlaps an existing reservation.";

    private final ResourceRepository resources;
    private final ReservationRepository reservations;
    private final ReservationPolicyRepository policies;
    private final AvailabilityService availability;
    private final OrganizationAccess organizationAccess;
    private final ResourceAccess resourceAccess;
    private final ReservationMapper mapper;
    private final Clock clock;
    private final List<WaitlistHook> waitlistHooks;

    BookingTransaction(ResourceRepository resources, ReservationRepository reservations,
            ReservationPolicyRepository policies, AvailabilityService availability,
            OrganizationAccess organizationAccess, ResourceAccess resourceAccess, ReservationMapper mapper, Clock clock,
            List<WaitlistHook> waitlistHooks) {
        this.resources = resources;
        this.reservations = reservations;
        this.policies = policies;
        this.availability = availability;
        this.organizationAccess = organizationAccess;
        this.resourceAccess = resourceAccess;
        this.mapper = mapper;
        this.clock = clock;
        this.waitlistHooks = waitlistHooks;
    }

    @Transactional
    BookingResult execute(UUID resourceId, BookReservationRequest request, String idempotencyKey) {
        UUID userId = currentUser();
        Resource resource = resources.findByIdForUpdate(resourceId)
                .orElseThrow(() -> new NotFoundException("Resource not found."));
        ZoneId zone = ZoneId.of(resource.getTimeZone());
        TimeInterval requested = interval(request, zone);
        String fingerprint = RequestFingerprint.of(resourceId, requested.start(), requested.end());

        Optional<Reservation> earlier = reservations.findByUserIdAndIdempotencyKey(userId, idempotencyKey);
        if (earlier.isPresent()) {
            return replay(earlier.get(), fingerprint);
        }

        if (resource.getStatus() == ResourceStatus.INACTIVE) {
            if (!resourceAccess.canManage(resourceId)) {
                throw new NotFoundException("Resource not found.");
            }
            throw new BusinessRuleException("This resource is inactive and cannot be booked.");
        }
        if (resource.getStatus() == ResourceStatus.UNDER_MAINTENANCE) {
            throw new BusinessRuleException("This resource is under maintenance and cannot be booked.");
        }

        Instant now = clock.instant();
        Rules rules = policies.findById(resourceId).map(ReservationPolicy::rules).orElse(ReservationPolicy.DEFAULTS);
        ReservationRules.validateBooking(rules, requested, zone, now,
                reservations.countActiveForUser(resourceId, userId, now));

        SlotCheck slot = availability.checkSlot(resourceId, requested, zone);
        if (slot == SlotCheck.OUTSIDE_OPERATING_HOURS) {
            throw new BusinessRuleException("The requested time is outside the resource's operating hours.");
        }
        if (slot == SlotCheck.OVERLAPS_MAINTENANCE) {
            throw new BusinessRuleException("The requested time overlaps a maintenance period.");
        }
        // Waiters come first: release offers that ran out and hand freed time to the queue before this booking
        // looks at the slot. Same transaction, resource row already locked.
        waitlistHooks.forEach(hook -> hook.settle(resourceId));
        if (reservations.countOverlapping(resourceId, requested.start(), requested.end()) > 0) {
            throw new SlotTakenException();
        }

        Reservation saved = reservations.saveAndFlush(new Reservation(resource.getOrganizationId(), resourceId, userId,
                requested.start(), requested.end(), idempotencyKey, fingerprint));
        return new BookingResult(mapper.map(saved), false);
    }

    /**
     * After a unique-constraint race on the idempotency key: runs in a fresh transaction (the failed one is
     * gone) and either returns the winner's reservation or reports the key reuse.
     */
    @Transactional(readOnly = true)
    BookingResult replayAfterRace(UUID resourceId, BookReservationRequest request, String idempotencyKey) {
        UUID userId = currentUser();
        Resource resource = resources.findById(resourceId).orElseThrow(() -> new NotFoundException("Resource not found."));
        TimeInterval requested = interval(request, ZoneId.of(resource.getTimeZone()));
        Reservation earlier = reservations.findByUserIdAndIdempotencyKey(userId, idempotencyKey)
                .orElseThrow(() -> new ConflictException("The request conflicts with a concurrent one; please retry."));
        return replay(earlier, RequestFingerprint.of(resourceId, requested.start(), requested.end()));
    }

    private BookingResult replay(Reservation earlier, String fingerprint) {
        if (!earlier.getRequestFingerprint().equals(fingerprint)) {
            throw new ConflictException("This Idempotency-Key was already used for a different request.");
        }
        return new BookingResult(mapper.map(earlier), true);
    }

    private UUID currentUser() {
        return organizationAccess.currentUserId().orElseThrow(() -> new AccessDeniedException("Authentication required."));
    }

    private static TimeInterval interval(BookReservationRequest request, ZoneId zone) {
        Instant start = ZonedInput.parse(request.start(), zone);
        Instant end = ZonedInput.parse(request.end(), zone);
        if (!end.isAfter(start)) {
            throw new BusinessRuleException("The end of a reservation must be after its start.");
        }
        return new TimeInterval(start, end);
    }
}
