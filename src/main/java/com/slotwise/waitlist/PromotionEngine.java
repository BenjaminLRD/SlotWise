package com.slotwise.waitlist;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.slotwise.common.SimulatedFacility;
import com.slotwise.common.exception.BusinessRuleException;
import com.slotwise.notification.NotificationService;
import com.slotwise.notification.NotificationType;
import com.slotwise.organization.OrganizationMemberRepository;
import com.slotwise.reservation.ReservationHolds;
import com.slotwise.reservation.ReservationPolicy.Rules;
import com.slotwise.reservation.ReservationRules;
import com.slotwise.resource.AvailabilityService;
import com.slotwise.resource.Resource;
import com.slotwise.resource.ResourceRepository;
import com.slotwise.resource.ResourceStatus;
import com.slotwise.resource.SlotCheck;
import com.slotwise.resource.TimeInterval;

import java.time.Clock;

/**
 * The queue logic of one resource. It never opens a transaction and never takes the resource lock itself: the
 * caller (booking, cancellation, join, accept, decline, the worker) has already locked the resource row inside
 * the transaction this runs in. That single lock is what makes every method here safe against every other
 * writer, in this or any other application instance.
 *
 * <h2>{@link #settle}</h2>
 * <ol>
 *   <li><b>Expire</b> offers whose time ran out: release the hold, close the entry EXPIRED, notify the user.</li>
 *   <li><b>Promote</b>: walk the WAITING entries in FIFO order (earliest {@code created_at}, then id) and, for
 *       each one, decide:
 *       <ul>
 *         <li><b>Offer it</b> if its whole interval is free (no CONFIRMED or OFFERED overlap) and it is valid
 *             and within the user's limit: insert an OFFERED hold, mark the entry OFFERED, notify.</li>
 *         <li><b>Close it</b> if it can never be served in its present form: start too close or passed (EXPIRED),
 *             or resource inactive / user lost access / rules, schedule or maintenance exclude it (INELIGIBLE).
 *             The user is notified; the queue moves on.</li>
 *         <li><b>Keep it waiting</b> if it is only blocked for now: someone else holds an overlapping interval,
 *             or the user is at their active-reservation limit. It does not stop later entries from being
 *             considered.</li>
 *       </ul></li>
 * </ol>
 * Because each entry is judged independently and in order, requests for non-overlapping times never block each
 * other, and of two overlapping requests the earlier wins (the later then sees the earlier one's hold).
 */
@Component
class PromotionEngine {

    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    /** Why an entry is closed instead of offered. */
    record Invalid(WaitlistStatus status, CloseReason reason, String message) {
    }

    private final ResourceRepository resources;
    private final WaitlistRepository entries;
    private final ReservationHolds holds;
    private final AvailabilityService availability;
    private final OrganizationMemberRepository members;
    private final NotificationService notifications;
    private final WaitlistProperties properties;
    private final Clock clock;

    PromotionEngine(ResourceRepository resources, WaitlistRepository entries, ReservationHolds holds,
            AvailabilityService availability, OrganizationMemberRepository members, NotificationService notifications,
            WaitlistProperties properties, Clock clock) {
        this.resources = resources;
        this.entries = entries;
        this.holds = holds;
        this.availability = availability;
        this.members = members;
        this.notifications = notifications;
        this.properties = properties;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    void settle(UUID resourceId) {
        Optional<Resource> found = resources.findById(resourceId);
        if (found.isEmpty()) {
            return;
        }
        Resource resource = found.get();
        Instant now = clock.instant();
        expireDueOffers(resource, now);
        promote(resource, now);
    }

    // ---- expiry -------------------------------------------------------------------------------------

    private void expireDueOffers(Resource resource, Instant now) {
        for (WaitlistEntry entry : entries.findDueOffersForUpdate(resource.getId(), now)) {
            holds.release(entry.getReservationId(), null, "Waitlist offer expired", now);
            entry.close(WaitlistStatus.EXPIRED, CloseReason.OFFER_EXPIRED, null, now);
            notifications.notify(entry.getUserId(), NotificationType.WAITLIST_OFFER_EXPIRED, "Your offer expired",
                    resource.getName() + ": the offer for " + describe(entry, zone(resource))
                            + " was not accepted in time and has been released."
                            + SimulatedFacility.suffixFor(resource.getCategory()),
                    link(entry));
        }
    }

    // ---- promotion ----------------------------------------------------------------------------------

    private void promote(Resource resource, Instant now) {
        List<WaitlistEntry> queue = entries.findQueueForUpdate(resource.getId());
        if (queue.isEmpty()) {
            return;
        }
        ZoneId zone = zone(resource);
        Rules rules = holds.rulesOf(resource.getId());
        for (WaitlistEntry entry : queue) {
            TimeInterval interval = new TimeInterval(entry.getStartsAt(), entry.getEndsAt());

            Optional<Invalid> invalid = tooSoon(entry, rules, now);
            if (invalid.isEmpty()) {
                invalid = validity(resource, entry, zone);
            }
            if (invalid.isEmpty()) {
                invalid = policyViolation(rules, interval, zone, now);
            }
            if (invalid.isPresent()) {
                close(resource, entry, invalid.get(), now);
                continue;
            }
            if (holds.isOccupied(resource.getId(), entry.getStartsAt(), entry.getEndsAt())) {
                continue; // someone holds an overlapping interval for now: keep waiting
            }
            if (holds.activeCount(resource.getId(), entry.getUserId(), now) >= rules.maxActivePerUser()) {
                continue; // at their limit for now: keep waiting, do not block anyone else
            }
            offer(resource, entry, now);
        }
    }

    private void offer(Resource resource, WaitlistEntry entry, Instant now) {
        Instant expires = now.plus(properties.offerDuration());
        if (expires.isAfter(entry.getStartsAt())) {
            expires = entry.getStartsAt(); // an offer never outlives the start of the time it holds
        }
        UUID hold = holds.place(entry.getOrganizationId(), resource.getId(), entry.getUserId(), entry.getStartsAt(),
                entry.getEndsAt(), entry.getId(), expires);
        entry.offer(hold, now, expires);
        ZoneId zone = zone(resource);
        notifications.notify(entry.getUserId(), NotificationType.WAITLIST_OFFER, "A time is offered to you",
                resource.getName() + ": " + describe(entry, zone) + " is being held for you until "
                        + WHEN.format(expires.atZone(zone)) + " (" + zone + "). Accept it to confirm the reservation."
                        + SimulatedFacility.suffixFor(resource.getCategory()),
                link(entry));
    }

    // ---- validity -----------------------------------------------------------------------------------

    /**
     * Whether the entry can still be served in principle (not whether the time is free right now): the resource
     * is open for booking, the user still has access, and the schedule and maintenance allow the interval.
     * Used both when offering and when an offer is accepted.
     */
    Optional<Invalid> validity(Resource resource, WaitlistEntry entry, ZoneId zone) {
        if (resource.getStatus() != ResourceStatus.ACTIVE) {
            return Optional.of(new Invalid(WaitlistStatus.INELIGIBLE, CloseReason.NO_LONGER_VALID,
                    "The resource is no longer open for booking."));
        }
        if (members.findActiveRole(entry.getOrganizationId(), entry.getUserId()).isEmpty()) {
            return Optional.of(new Invalid(WaitlistStatus.INELIGIBLE, CloseReason.NO_LONGER_VALID,
                    "You no longer have access to this resource."));
        }
        SlotCheck slot = availability.checkSlot(resource.getId(),
                new TimeInterval(entry.getStartsAt(), entry.getEndsAt()), zone);
        return switch (slot) {
            case OUTSIDE_OPERATING_HOURS -> Optional.of(new Invalid(WaitlistStatus.INELIGIBLE,
                    CloseReason.NO_LONGER_VALID, "The requested time is outside the resource's operating hours."));
            case OVERLAPS_MAINTENANCE -> Optional.of(new Invalid(WaitlistStatus.INELIGIBLE,
                    CloseReason.NO_LONGER_VALID, "The requested time overlaps a maintenance period."));
            case AVAILABLE -> Optional.empty();
        };
    }

    private static Optional<Invalid> tooSoon(WaitlistEntry entry, Rules rules, Instant now) {
        if (entry.getStartsAt().isBefore(now.plus(Duration.ofMinutes(rules.minNoticeMinutes())))) {
            return Optional.of(new Invalid(WaitlistStatus.EXPIRED, CloseReason.START_PASSED,
                    "The requested time starts too soon to be booked any more."));
        }
        return Optional.empty();
    }

    private static Optional<Invalid> policyViolation(Rules rules, TimeInterval interval, ZoneId zone, Instant now) {
        try {
            // activeCount 0: the user's limit is a temporary condition, handled separately (keep waiting).
            ReservationRules.validateBooking(rules, interval, zone, now, 0);
            return Optional.empty();
        } catch (BusinessRuleException ex) {
            return Optional.of(new Invalid(WaitlistStatus.INELIGIBLE, CloseReason.NO_LONGER_VALID, ex.getMessage()));
        }
    }

    // ---- helpers ------------------------------------------------------------------------------------

    /** Closes a WAITING or OFFERED entry as invalid, releasing its hold if it has one, and tells the user. */
    void close(Resource resource, WaitlistEntry entry, Invalid why, Instant now) {
        if (entry.getStatus() == WaitlistStatus.OFFERED) {
            holds.release(entry.getReservationId(), null, why.message(), now);
        }
        entry.close(why.status(), why.reason(), why.message(), now);
        boolean expired = why.status() == WaitlistStatus.EXPIRED;
        notifications.notify(entry.getUserId(),
                expired ? NotificationType.WAITLIST_REQUEST_EXPIRED : NotificationType.WAITLIST_INELIGIBLE,
                expired ? "Your waitlist request ended" : "Your waitlist request can no longer be served",
                resource.getName() + ": " + describe(entry, zone(resource)) + ". " + why.message()
                        + SimulatedFacility.suffixFor(resource.getCategory()), link(entry));
    }

    static ZoneId zone(Resource resource) {
        return ZoneId.of(resource.getTimeZone());
    }

    private static String describe(WaitlistEntry entry, ZoneId zone) {
        return WHEN.format(entry.getStartsAt().atZone(zone)) + " to " + WHEN.format(entry.getEndsAt().atZone(zone))
                + " (" + zone + ")";
    }

    private static String link(WaitlistEntry entry) {
        return "/waitlist/" + entry.getId();
    }
}
