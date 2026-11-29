package com.slotwise.waitlist;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.slotwise.common.exception.BusinessRuleException;
import com.slotwise.common.exception.ConflictException;
import com.slotwise.common.exception.NotFoundException;
import com.slotwise.organization.OrganizationAccess;
import com.slotwise.reservation.ReservationHolds;
import com.slotwise.reservation.ReservationPolicy.Rules;
import com.slotwise.reservation.ReservationRules;
import com.slotwise.reservation.dto.ReservationResponse;
import com.slotwise.resource.AvailabilityService;
import com.slotwise.resource.Resource;
import com.slotwise.resource.ResourceAccess;
import com.slotwise.resource.ResourceRepository;
import com.slotwise.resource.ResourceStatus;
import com.slotwise.resource.SlotCheck;
import com.slotwise.resource.TimeInterval;
import com.slotwise.resource.ZonedInput;
import com.slotwise.waitlist.dto.JoinWaitlistRequest;

/**
 * The transactional core of the waitlist, one public method per state-changing operation. Like
 * {@code BookingTransaction} it lives in its own bean so that {@link WaitlistService} can translate database
 * errors <em>after</em> the transaction has rolled back.
 *
 * <p><b>Lock order, identical everywhere:</b> the resource row first ({@code SELECT ... FOR UPDATE}), then the
 * waitlist entries, then reservation rows. Entry-addressed operations first read the entry's resource id
 * without a lock, lock that resource, and only then lock and re-read the entry. Booking and cancellation in the
 * reservation module follow the same order, so these paths cannot deadlock with each other and every writer of
 * one resource is serialized.
 */
@Component
class WaitlistOperations {

    /** What an accept attempt led to. Terminal outcomes other than ACCEPTED are committed before they are reported. */
    enum AcceptKind { ACCEPTED, EXPIRED, INELIGIBLE }

    record AcceptOutcome(AcceptKind kind, ReservationResponse reservation, boolean replayed, String message) {
    }

    record JoinOutcome(WaitlistEntry entry, boolean replayed) {
    }

    private final ResourceRepository resources;
    private final WaitlistRepository entries;
    private final PromotionEngine engine;
    private final ReservationHolds holds;
    private final AvailabilityService availability;
    private final ResourceAccess resourceAccess;
    private final OrganizationAccess organizationAccess;
    private final WaitlistProperties properties;
    private final Clock clock;

    WaitlistOperations(ResourceRepository resources, WaitlistRepository entries, PromotionEngine engine,
            ReservationHolds holds, AvailabilityService availability, ResourceAccess resourceAccess,
            OrganizationAccess organizationAccess, WaitlistProperties properties, Clock clock) {
        this.resources = resources;
        this.entries = entries;
        this.engine = engine;
        this.holds = holds;
        this.availability = availability;
        this.resourceAccess = resourceAccess;
        this.organizationAccess = organizationAccess;
        this.properties = properties;
        this.clock = clock;
    }

    // ---- join ---------------------------------------------------------------------------------------

    /**
     * Adds the caller to the resource's waitlist for one exact interval. Everything happens under the resource
     * lock, which is also what booking takes, so "is the interval occupied?" cannot change between the check
     * and the insert: a booking that frees or takes the time waits for this transaction, or the other way round.
     */
    @Transactional
    JoinOutcome join(UUID resourceId, JoinWaitlistRequest request) {
        UUID userId = currentUser();
        Resource resource = resources.findByIdForUpdate(resourceId)
                .orElseThrow(() -> new NotFoundException("Resource not found."));
        ZoneId zone = ZoneId.of(resource.getTimeZone());
        Instant start = ZonedInput.parse(request.start(), zone);
        Instant end = ZonedInput.parse(request.end(), zone);
        if (!end.isAfter(start)) {
            throw new BusinessRuleException("The end of the requested time must be after its start.");
        }
        TimeInterval requested = new TimeInterval(start, end);

        // Serve the queue first, so "occupied" below reflects releases and offers that are already due.
        engine.settle(resourceId);

        Optional<WaitlistEntry> already = entries.findActive(userId, resourceId, start, end);
        if (already.isPresent()) {
            return new JoinOutcome(already.get(), true);
        }

        if (resource.getStatus() == ResourceStatus.INACTIVE) {
            if (!resourceAccess.canManage(resourceId)) {
                throw new NotFoundException("Resource not found.");
            }
            throw new BusinessRuleException("This resource is inactive and has no waitlist.");
        }
        if (resource.getStatus() == ResourceStatus.UNDER_MAINTENANCE) {
            throw new BusinessRuleException("This resource is under maintenance and cannot be booked.");
        }

        Instant now = clock.instant();
        Rules rules = holds.rulesOf(resourceId);
        // Same duration, grid, notice and advance rules as a booking. The user's active-reservation limit is a
        // temporary condition, so it is applied when an offer would be made, not when joining.
        ReservationRules.validateBooking(rules, requested, zone, now, 0);
        SlotCheck slot = availability.checkSlot(resourceId, requested, zone);
        if (slot == SlotCheck.OUTSIDE_OPERATING_HOURS) {
            throw new BusinessRuleException("The requested time is outside the resource's operating hours.");
        }
        if (slot == SlotCheck.OVERLAPS_MAINTENANCE) {
            throw new BusinessRuleException("The requested time overlaps a maintenance period.");
        }
        if (!holds.isOccupied(resourceId, start, end)) {
            throw new ConflictException(
                    "That time is currently available, so there is nothing to wait for. Book it instead.");
        }
        if (entries.countActive(userId, resourceId) >= properties.maxActivePerUser()) {
            throw new BusinessRuleException("You already have the maximum of " + properties.maxActivePerUser()
                    + " active waitlist entries for this resource.");
        }

        // Strictly increasing created_at per resource, so FIFO order is exact even with equal clock readings.
        Instant createdAt = entries.latestCreatedAt(resourceId)
                .filter(latest -> !latest.isBefore(now)).map(latest -> latest.plus(1, ChronoUnit.MICROS)).orElse(now);
        WaitlistEntry entry = entries.saveAndFlush(
                new WaitlistEntry(resource.getOrganizationId(), resourceId, userId, start, end, createdAt));
        return new JoinOutcome(entry, false);
    }

    // ---- accept -------------------------------------------------------------------------------------

    /**
     * Accepts the caller's offer: the hold becomes a confirmed reservation and the entry BOOKED, atomically.
     * Accepting twice returns the same reservation. If the offer ran out (or the time stopped being valid) the
     * entry is closed and the interval released in this transaction, and the outcome says so.
     */
    @Transactional
    AcceptOutcome accept(UUID entryId) {
        UUID userId = currentUser();
        Resource resource = lockResourceOf(entryId);
        WaitlistEntry entry = lockOwnEntry(entryId, userId);
        Instant now = clock.instant();

        if (entry.getStatus() == WaitlistStatus.BOOKED) {
            return new AcceptOutcome(AcceptKind.ACCEPTED, holds.view(entry.getReservationId()), true, null);
        }
        if (entry.getStatus() == WaitlistStatus.EXPIRED && entry.getCloseReason() == CloseReason.OFFER_EXPIRED) {
            return new AcceptOutcome(AcceptKind.EXPIRED, null, false, null);
        }
        if (entry.getStatus() != WaitlistStatus.OFFERED) {
            throw new ConflictException("This waitlist entry has no pending offer (it is "
                    + entry.getStatus().name().toLowerCase() + ").");
        }
        if (!now.isBefore(entry.getOfferExpiresAt())) {
            engine.settle(resource.getId()); // expires this offer and offers the time to the next waiter
            return new AcceptOutcome(AcceptKind.EXPIRED, null, false, null);
        }
        Optional<PromotionEngine.Invalid> invalid = engine.validity(resource, entry, PromotionEngine.zone(resource));
        if (invalid.isPresent()) {
            engine.close(resource, entry, invalid.get(), now);
            engine.settle(resource.getId());
            return new AcceptOutcome(AcceptKind.INELIGIBLE, null, false, invalid.get().message());
        }
        ReservationResponse reservation = holds.confirm(entry.getReservationId(), now);
        entry.book(now);
        entries.saveAndFlush(entry);
        return new AcceptOutcome(AcceptKind.ACCEPTED, reservation, false, null);
    }

    // ---- decline / cancel ---------------------------------------------------------------------------

    /** Declines the caller's pending offer, releasing the hold and serving the next waiter. Repeats are harmless. */
    @Transactional
    WaitlistEntry decline(UUID entryId) {
        return end(entryId, true);
    }

    /** Withdraws the caller's waiting request or pending offer. Repeats are harmless. */
    @Transactional
    WaitlistEntry cancel(UUID entryId) {
        return end(entryId, false);
    }

    private WaitlistEntry end(UUID entryId, boolean declining) {
        UUID userId = currentUser();
        Resource resource = lockResourceOf(entryId);
        WaitlistEntry entry = lockOwnEntry(entryId, userId);
        Instant now = clock.instant();
        switch (entry.getStatus()) {
            case OFFERED -> {
                holds.release(entry.getReservationId(), userId,
                        declining ? "Offer declined" : "Offer withdrawn by the user", now);
                entry.close(WaitlistStatus.CANCELLED, declining ? CloseReason.DECLINED : CloseReason.CANCELLED_BY_USER,
                        null, now);
                entries.saveAndFlush(entry);
                engine.settle(resource.getId()); // the freed time goes to the next eligible waiter
            }
            case WAITING -> {
                if (declining) {
                    throw new ConflictException("There is no offer to decline; cancel the waiting request instead.");
                }
                entry.close(WaitlistStatus.CANCELLED, CloseReason.CANCELLED_BY_USER, null, now);
                entries.saveAndFlush(entry);
            }
            case BOOKED -> throw new ConflictException(
                    "This offer was already accepted; cancel the reservation instead.");
            case EXPIRED, CANCELLED, INELIGIBLE -> {
                // already finished: nothing to do
            }
        }
        return entry;
    }

    // ---- worker -------------------------------------------------------------------------------------

    /** One resource's sweep: expire due offers and serve the queue. Safe to run repeatedly and concurrently. */
    @Transactional
    void settleResource(UUID resourceId) {
        if (resources.findByIdForUpdate(resourceId).isPresent()) {
            engine.settle(resourceId);
        }
    }

    // ---- helpers ------------------------------------------------------------------------------------

    private Resource lockResourceOf(UUID entryId) {
        WaitlistRef ref = entries.findRef(entryId).orElseThrow(() -> new NotFoundException("Waitlist entry not found."));
        return resources.findByIdForUpdate(ref.resourceId())
                .orElseThrow(() -> new NotFoundException("Resource not found."));
    }

    private WaitlistEntry lockOwnEntry(UUID entryId, UUID userId) {
        WaitlistEntry entry = entries.findByIdForUpdate(entryId)
                .orElseThrow(() -> new NotFoundException("Waitlist entry not found."));
        if (!entry.getUserId().equals(userId)) {
            throw new AccessDeniedException("Not your waitlist entry.");
        }
        return entry;
    }

    private UUID currentUser() {
        return organizationAccess.currentUserId().orElseThrow(() -> new AccessDeniedException("Authentication required."));
    }
}
