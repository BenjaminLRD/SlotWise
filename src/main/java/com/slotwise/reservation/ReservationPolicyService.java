package com.slotwise.reservation;

import java.util.UUID;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.slotwise.common.exception.BusinessRuleException;
import com.slotwise.common.exception.NotFoundException;
import com.slotwise.organization.OrganizationAccess;
import com.slotwise.reservation.ReservationPolicy.Rules;
import com.slotwise.reservation.dto.ReservationPolicyRequest;
import com.slotwise.reservation.dto.ReservationPolicyResponse;
import com.slotwise.resource.ResourceRepository;

/**
 * Per-resource booking policy. Any member can read it (the booking form needs it); only administrators of the
 * resource's organization can change it. Resource managers have no write access.
 */
@Service
public class ReservationPolicyService {

    private final ReservationPolicyRepository policies;
    private final ResourceRepository resources;
    private final OrganizationAccess organizationAccess;

    ReservationPolicyService(ReservationPolicyRepository policies, ResourceRepository resources,
            OrganizationAccess organizationAccess) {
        this.policies = policies;
        this.resources = resources;
        this.organizationAccess = organizationAccess;
    }

    @PreAuthorize("@resourceAccess.isMemberOfOwner(#resourceId)")
    @Transactional(readOnly = true)
    public ReservationPolicyResponse get(UUID resourceId) {
        return policies.findById(resourceId)
                .map(policy -> ReservationPolicyResponse.of(resourceId, policy.rules(), false))
                .orElseGet(() -> ReservationPolicyResponse.of(resourceId, ReservationPolicy.DEFAULTS, true));
    }

    @PreAuthorize("@resourceAccess.isAdminOfOwner(#resourceId)")
    @Transactional
    public ReservationPolicyResponse update(UUID resourceId, ReservationPolicyRequest request) {
        Rules rules = new Rules(request.minDurationMinutes(), request.maxDurationMinutes(), request.slotMinutes(),
                request.maxAdvanceDays(), request.minNoticeMinutes(), request.cancellationCutoffMinutes(),
                request.maxActivePerUser());
        validate(rules);
        resources.findByIdForUpdate(resourceId).orElseThrow(() -> new NotFoundException("Resource not found."));
        UUID by = organizationAccess.currentUserId()
                .orElseThrow(() -> new AccessDeniedException("Authentication required."));
        ReservationPolicy policy = policies.findById(resourceId).orElse(null);
        if (policy == null) {
            policy = new ReservationPolicy(resourceId, rules, by);
        } else {
            policy.apply(rules, by);
        }
        return ReservationPolicyResponse.of(resourceId, policies.saveAndFlush(policy).rules(), false);
    }

    /** The cross-field rules that Bean Validation cannot express (the database repeats them as checks). */
    static void validate(Rules rules) {
        if (rules.minDurationMinutes() > rules.maxDurationMinutes()) {
            throw new BusinessRuleException("The minimum duration cannot exceed the maximum duration.");
        }
        if (rules.minDurationMinutes() % rules.slotMinutes() != 0 || rules.maxDurationMinutes() % rules.slotMinutes() != 0) {
            throw new BusinessRuleException("Minimum and maximum duration must be multiples of the slot length.");
        }
    }
}
