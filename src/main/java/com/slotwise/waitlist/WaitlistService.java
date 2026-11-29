package com.slotwise.waitlist;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.slotwise.common.exception.BusinessRuleException;
import com.slotwise.common.exception.ConflictException;
import com.slotwise.common.exception.NotFoundException;
import com.slotwise.common.web.PageResponse;
import com.slotwise.organization.MembershipStatus;
import com.slotwise.organization.OrganizationAccess;
import com.slotwise.organization.OrganizationMemberRepository;
import com.slotwise.organization.OrganizationStatus;
import com.slotwise.reservation.ConstraintViolations;
import com.slotwise.resource.ResourceRepository;
import com.slotwise.waitlist.WaitlistOperations.AcceptOutcome;
import com.slotwise.waitlist.WaitlistOperations.JoinOutcome;
import com.slotwise.waitlist.dto.AcceptResult;
import com.slotwise.waitlist.dto.JoinResult;
import com.slotwise.waitlist.dto.JoinWaitlistRequest;
import com.slotwise.waitlist.dto.WaitlistEntryResponse;
import com.slotwise.waitlist.dto.WaitlistQueueItem;

/**
 * The waitlist's public service: authorization and error translation around {@link WaitlistOperations}.
 *
 * <p>The write methods are deliberately <em>not</em> transactional. A database error inside an operation rolls
 * its transaction back completely and only then reaches this class, which translates the few expected
 * concurrency failures (a duplicate entry, a lost overlap race, a deadlock victim) into clean 409s. Anything
 * else propagates unchanged and ends as a generic 500: unexpected failures are not disguised as conflicts.
 */
@Service
public class WaitlistService {

    private static final int MAX_PAGE_SIZE = 100;
    static final String DUPLICATE = "uq_waitlist_active_request";

    private final WaitlistOperations operations;
    private final WaitlistRepository entries;
    private final ResourceRepository resources;
    private final OrganizationMemberRepository memberships;
    private final OrganizationAccess organizationAccess;
    private final WaitlistMapper mapper;

    WaitlistService(WaitlistOperations operations, WaitlistRepository entries, ResourceRepository resources,
            OrganizationMemberRepository memberships, OrganizationAccess organizationAccess, WaitlistMapper mapper) {
        this.operations = operations;
        this.entries = entries;
        this.resources = resources;
        this.memberships = memberships;
        this.organizationAccess = organizationAccess;
        this.mapper = mapper;
    }

    /**
     * Joins the caller to the resource's waitlist for an exact interval. 409 if the interval is actually free
     * (book it instead); a repeat of the same request returns the existing entry ({@code replayed = true}).
     */
    @PreAuthorize("@resourceAccess.isMemberOfOwner(#resourceId)")
    public JoinResult join(UUID resourceId, JoinWaitlistRequest request) {
        JoinOutcome outcome = guard(() -> operations.join(resourceId, request));
        return new JoinResult(view(outcome.entry()), outcome.replayed());
    }

    @PreAuthorize("@waitlistAccess.isOwner(#entryId)")
    public AcceptResult accept(UUID entryId) {
        AcceptOutcome outcome = guard(() -> operations.accept(entryId));
        return switch (outcome.kind()) {
            case ACCEPTED -> new AcceptResult(outcome.reservation(), outcome.replayed());
            case EXPIRED -> throw new OfferExpiredException();
            case INELIGIBLE -> throw new BusinessRuleException("The offer was withdrawn: " + outcome.message());
        };
    }

    @PreAuthorize("@waitlistAccess.isOwner(#entryId)")
    public WaitlistEntryResponse decline(UUID entryId) {
        return view(guard(() -> operations.decline(entryId)));
    }

    @PreAuthorize("@waitlistAccess.isOwner(#entryId)")
    public WaitlistEntryResponse cancel(UUID entryId) {
        return view(guard(() -> operations.cancel(entryId)));
    }

    @PreAuthorize("@waitlistAccess.isOwner(#entryId)")
    @Transactional(readOnly = true)
    public WaitlistEntryResponse get(UUID entryId) {
        return mapper.forOwner(entries.findById(entryId).orElseThrow(() -> new NotFoundException("Waitlist entry not found.")));
    }

    /** The caller's own entries, in organizations where they are still an active member. */
    @Transactional(readOnly = true)
    public PageResponse<WaitlistEntryResponse> listMine(WaitlistView view, int page, int size) {
        UUID userId = organizationAccess.currentUserId()
                .orElseThrow(() -> new AccessDeniedException("Authentication required."));
        Set<UUID> organizations = new HashSet<>();
        memberships.findAllByUser(userId).forEach(member -> {
            if (member.getStatus() == MembershipStatus.ACTIVE
                    && member.getOrganization().getStatus() == OrganizationStatus.ACTIVE) {
                organizations.add(member.getOrganization().getId());
            }
        });
        WaitlistView shown = view == null ? WaitlistView.ALL : view;
        Specification<WaitlistEntry> spec = (root, q, cb) -> organizations.isEmpty() ? cb.disjunction()
                : cb.and(cb.equal(root.get("userId"), userId), root.get("organizationId").in(organizations));
        spec = spec.and(statusFilter(shown));
        Sort sort = shown == WaitlistView.ACTIVE ? Sort.by("createdAt", "id")
                : Sort.by(Sort.Order.desc("createdAt"), Sort.Order.asc("id"));
        Page<WaitlistEntry> result = entries.findAll(spec, pageable(page, size, sort));
        return new PageResponse<>(mapper.forOwner(result.getContent()), result.getNumber(), result.getSize(),
                result.getTotalElements(), result.getTotalPages());
    }

    /**
     * The queue of a resource for administrators and the resource's managers, earliest request first. It shows
     * the requested times, order and state but identifies nobody.
     */
    @PreAuthorize("@resourceAccess.canManage(#resourceId)")
    @Transactional(readOnly = true)
    public PageResponse<WaitlistQueueItem> listForResource(UUID resourceId, WaitlistView view, int page, int size) {
        if (!resources.existsById(resourceId)) {
            throw new NotFoundException("Resource not found.");
        }
        WaitlistView shown = view == null ? WaitlistView.ACTIVE : view;
        Specification<WaitlistEntry> spec = (root, q, cb) -> cb.equal(root.get("resourceId"), resourceId);
        PageRequest pageable = pageable(page, size, Sort.by("createdAt", "id"));
        Page<WaitlistEntry> result = entries.findAll(spec.and(statusFilter(shown)), pageable);
        return new PageResponse<>(mapper.forManagers(result.getContent(), (int) pageable.getOffset()),
                result.getNumber(), result.getSize(), result.getTotalElements(), result.getTotalPages());
    }

    private static Specification<WaitlistEntry> statusFilter(WaitlistView view) {
        List<WaitlistStatus> active = List.of(WaitlistStatus.WAITING, WaitlistStatus.OFFERED);
        return (root, q, cb) -> switch (view) {
            case ACTIVE -> root.get("status").in(active);
            case HISTORY -> cb.not(root.get("status").in(active));
            case ALL -> cb.conjunction();
        };
    }

    private static PageRequest pageable(int page, int size, Sort sort) {
        return PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), MAX_PAGE_SIZE), sort);
    }

    /** Reads an entry back after the write transaction is over, so the response shows committed state. */
    WaitlistEntryResponse view(WaitlistEntry entry) {
        return mapper.forOwner(entries.findById(entry.getId()).orElse(entry));
    }

    private static <T> T guard(Supplier<T> operation) {
        try {
            return operation.get();
        } catch (DataIntegrityViolationException ex) {
            if (ConstraintViolations.violated(ex, DUPLICATE)) {
                throw new ConflictException("You are already waiting for exactly that time.");
            }
            if (ConstraintViolations.violated(ex, ConstraintViolations.OVERLAP)) {
                throw new ConflictException("The time was taken by a competing request; please retry.");
            }
            throw ex;
        } catch (PessimisticLockingFailureException ex) {
            throw new ConflictException("The system was busy handling a competing request; please retry.");
        }
    }
}
