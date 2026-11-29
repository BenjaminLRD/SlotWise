package com.slotwise.reservation;

import java.time.Clock;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.slotwise.common.exception.BadRequestException;
import com.slotwise.common.exception.ConflictException;
import com.slotwise.common.exception.NotFoundException;
import com.slotwise.common.web.PageResponse;
import com.slotwise.organization.MembershipStatus;
import com.slotwise.organization.OrganizationAccess;
import com.slotwise.organization.OrganizationMemberRepository;
import com.slotwise.organization.OrganizationStatus;
import com.slotwise.reservation.ReservationPolicy.Rules;
import com.slotwise.reservation.dto.BookReservationRequest;
import com.slotwise.reservation.dto.BookingResult;
import com.slotwise.reservation.dto.ReservationResponse;

import jakarta.persistence.criteria.Predicate;

/**
 * Booking, cancellation and reservation history.
 *
 * <p>{@link #book} is deliberately <em>not</em> transactional: the transaction is inside
 * {@link BookingTransaction}. A database error inside it rolls the whole transaction back before this method sees
 * it, so the exclusion-constraint violation is translated into a 409 outside any aborted transaction and no
 * further statement is ever issued on a poisoned connection.
 */
@Service
public class ReservationService {

    private static final Pattern KEY = Pattern.compile("[\\x21-\\x7E]{8,100}");
    private static final int MAX_PAGE_SIZE = 100;

    private final BookingTransaction booking;
    private final ReservationRepository reservations;
    private final ReservationPolicyRepository policies;
    private final com.slotwise.resource.ResourceRepository resources;
    private final OrganizationMemberRepository memberships;
    private final OrganizationAccess organizationAccess;
    private final ReservationMapper mapper;
    private final Clock clock;
    private final List<WaitlistHook> waitlistHooks;

    ReservationService(BookingTransaction booking, ReservationRepository reservations,
            ReservationPolicyRepository policies, com.slotwise.resource.ResourceRepository resources,
            OrganizationMemberRepository memberships, OrganizationAccess organizationAccess,
            ReservationMapper mapper, Clock clock, List<WaitlistHook> waitlistHooks) {
        this.booking = booking;
        this.reservations = reservations;
        this.policies = policies;
        this.resources = resources;
        this.memberships = memberships;
        this.organizationAccess = organizationAccess;
        this.mapper = mapper;
        this.clock = clock;
        this.waitlistHooks = waitlistHooks;
    }

    /**
     * Books the resource for the authenticated user. The owner is always the caller; the request cannot name one.
     * A retry with the same key and the same meaning returns the original reservation ({@code replayed = true}).
     */
    @PreAuthorize("@resourceAccess.isMemberOfOwner(#request.resourceId())")
    public BookingResult book(BookReservationRequest request, String idempotencyKey) {
        if (idempotencyKey == null || !KEY.matcher(idempotencyKey).matches()) {
            throw new BadRequestException("Idempotency-Key must be 8 to 100 visible ASCII characters.");
        }
        if (idempotencyKey.startsWith(ReservationHolds.KEY_PREFIX)) {
            throw new BadRequestException("Idempotency-Key must not start with \"" + ReservationHolds.KEY_PREFIX + "\".");
        }
        try {
            return booking.execute(request.resourceId(), request, idempotencyKey);
        } catch (SlotTakenException ex) {
            // The refused transaction rolled back, including any expired offer it had released for the queue.
            // Commit that housekeeping on its own so a stale hold does not linger until the next sweep.
            settleQuietly(request.resourceId());
            throw ex;
        } catch (DataIntegrityViolationException ex) {
            if (ConstraintViolations.violated(ex, ConstraintViolations.OVERLAP)) {
                throw new ConflictException(BookingTransaction.SLOT_TAKEN);
            }
            if (ConstraintViolations.violated(ex, ConstraintViolations.IDEMPOTENCY)) {
                return booking.replayAfterRace(request.resourceId(), request, idempotencyKey);
            }
            throw ex;
        } catch (org.springframework.dao.PessimisticLockingFailureException ex) {
            // Deadlock or lock timeout: PostgreSQL aborted this transaction before anything was stored.
            throw new ConflictException("The system was busy handling a competing request; please retry.");
        }
    }

    private void settleQuietly(UUID resourceId) {
        for (WaitlistHook hook : waitlistHooks) {
            try {
                hook.settleInNewTransaction(resourceId);
            } catch (RuntimeException ignored) {
                // best effort: the periodic sweep does the same work
            }
        }
    }

    @PreAuthorize("@reservationAccess.canView(#reservationId)")
    @Transactional(readOnly = true)
    public ReservationResponse get(UUID reservationId) {
        return mapper.map(reservations.findById(reservationId)
                .orElseThrow(() -> new NotFoundException("Reservation not found.")));
    }

    /**
     * Cancels a reservation, releasing its time at commit. Owners are bound by the policy's cancellation cutoff;
     * administrators are not. Cancelling an already cancelled reservation is a harmless no-op that returns the
     * existing state, so retries have no extra effect. The reservation row is locked, so concurrent cancels are
     * serialized and only the first performs the transition.
     */
    @PreAuthorize("@reservationAccess.canCancel(#reservationId)")
    @Transactional
    public ReservationResponse cancel(UUID reservationId, String reason) {
        // Lock order everywhere: resource row first, then reservation rows (see docs/waitlists.md).
        ReservationRef ref = reservations.findRef(reservationId)
                .orElseThrow(() -> new NotFoundException("Reservation not found."));
        resources.findByIdForUpdate(ref.resourceId())
                .orElseThrow(() -> new NotFoundException("Resource not found."));
        Reservation reservation = reservations.findByIdForUpdate(reservationId)
                .orElseThrow(() -> new NotFoundException("Reservation not found."));
        if (reservation.isOffered()) {
            throw new ConflictException("This is a pending waitlist offer; accept or decline it from your waitlist.");
        }
        if (!reservation.isConfirmed()) {
            return mapper.map(reservation);
        }
        UUID caller = organizationAccess.currentUserId()
                .orElseThrow(() -> new AccessDeniedException("Authentication required."));
        Rules rules = policies.findById(reservation.getResourceId()).map(ReservationPolicy::rules)
                .orElse(ReservationPolicy.DEFAULTS);
        boolean privileged = organizationAccess.isAdmin(reservation.getOrganizationId());
        ReservationRules.validateCancellation(rules, reservation.getStartsAt(), reservation.getEndsAt(),
                clock.instant(), privileged);
        reservation.cancel(caller, reason == null || reason.isBlank() ? null : reason.strip(), clock.instant());
        ReservationResponse response = mapper.map(reservations.saveAndFlush(reservation));
        // The interval is free now: let the waitlist offer it, in this same transaction, so a crash cannot
        // leave the time released but the queue unnotified.
        waitlistHooks.forEach(hook -> hook.settle(reservation.getResourceId()));
        return response;
    }

    /** The caller's own reservations, in organizations where they are still an active member. */
    @Transactional(readOnly = true)
    public PageResponse<ReservationResponse> listMine(ReservationQuery query, int page, int size) {
        UUID userId = organizationAccess.currentUserId()
                .orElseThrow(() -> new AccessDeniedException("Authentication required."));
        Set<UUID> organizations = new HashSet<>();
        memberships.findAllByUser(userId).forEach(member -> {
            if (member.getStatus() == MembershipStatus.ACTIVE
                    && member.getOrganization().getStatus() == OrganizationStatus.ACTIVE) {
                organizations.add(member.getOrganization().getId());
            }
        });
        Specification<Reservation> spec = (root, q, cb) -> organizations.isEmpty() ? cb.disjunction()
                : cb.and(cb.equal(root.get("userId"), userId), root.get("organizationId").in(organizations));
        return page(spec.and(filters(query)), query, page, size);
    }

    /** All reservations of a resource: administrators and the resource's managers. */
    @PreAuthorize("@resourceAccess.canManage(#resourceId)")
    @Transactional(readOnly = true)
    public PageResponse<ReservationResponse> listForResource(UUID resourceId, ReservationQuery query, int page,
            int size) {
        if (!resources.existsById(resourceId)) {
            throw new NotFoundException("Resource not found.");
        }
        Specification<Reservation> spec = (root, q, cb) -> cb.equal(root.get("resourceId"), resourceId);
        return page(spec.and(filters(query)), query, page, size);
    }

    private Specification<Reservation> filters(ReservationQuery query) {
        java.time.Instant now = clock.instant();
        return (root, q, cb) -> {
            List<Predicate> all = new ArrayList<>();
            switch (query.viewOrAll()) {
                case UPCOMING -> {
                    all.add(cb.equal(root.get("status"), ReservationStatus.CONFIRMED));
                    all.add(cb.greaterThan(root.<java.time.Instant>get("endsAt"), now));
                }
                case PAST -> {
                    all.add(cb.equal(root.get("status"), ReservationStatus.CONFIRMED));
                    all.add(cb.lessThanOrEqualTo(root.<java.time.Instant>get("endsAt"), now));
                }
                case CANCELLED -> all.add(cb.equal(root.get("status"), ReservationStatus.CANCELLED));
                case ALL -> {
                }
            }
            if (query.resourceId() != null) {
                all.add(cb.equal(root.get("resourceId"), query.resourceId()));
            }
            if (query.from() != null) {
                all.add(cb.greaterThanOrEqualTo(root.<java.time.Instant>get("startsAt"), query.from()));
            }
            if (query.to() != null) {
                all.add(cb.lessThan(root.<java.time.Instant>get("startsAt"), query.to()));
            }
            return cb.and(all.toArray(Predicate[]::new));
        };
    }

    private PageResponse<ReservationResponse> page(Specification<Reservation> spec, ReservationQuery query, int page,
            int size) {
        Sort sort = query.viewOrAll() == ReservationView.UPCOMING ? Sort.by("startsAt", "id")
                : Sort.by(Sort.Order.desc("startsAt"), Sort.Order.asc("id"));
        Page<Reservation> result = reservations.findAll(spec,
                PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), MAX_PAGE_SIZE), sort));
        List<ReservationResponse> content = mapper.map(result.getContent());
        return new PageResponse<>(content, result.getNumber(), result.getSize(), result.getTotalElements(),
                result.getTotalPages());
    }
}
