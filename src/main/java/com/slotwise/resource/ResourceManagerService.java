package com.slotwise.resource;

import java.util.List;
import java.util.UUID;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.slotwise.common.exception.BusinessRuleException;
import com.slotwise.common.exception.ConflictException;
import com.slotwise.common.exception.NotFoundException;
import com.slotwise.common.web.PageResponse;
import com.slotwise.organization.MembershipStatus;
import com.slotwise.organization.OrganizationAccess;
import com.slotwise.organization.OrganizationMember;
import com.slotwise.organization.OrganizationMemberRepository;
import com.slotwise.organization.Role;
import com.slotwise.organization.dto.MemberResponse;
import com.slotwise.resource.dto.ManagerResponse;
import com.slotwise.resource.dto.ResourceResponse;

/**
 * Resource-level manager assignments. Assigning and removing is administrator-only, so a manager can never
 * widen their own (or anyone's) reach. Only an ACTIVE member whose organization role is RESOURCE_MANAGER can be
 * assigned. An assignment is <em>effective</em> only while that stays true (see
 * {@link ManagerAssignmentRepository#hasEffectiveAssignment}).
 */
@Service
public class ResourceManagerService {

    private final ManagerAssignmentRepository assignments;
    private final OrganizationMemberRepository members;
    private final OrganizationAccess organizationAccess;
    private final ResourceLoader loader;

    ResourceManagerService(ManagerAssignmentRepository assignments, OrganizationMemberRepository members,
            OrganizationAccess organizationAccess, ResourceLoader loader) {
        this.assignments = assignments;
        this.members = members;
        this.organizationAccess = organizationAccess;
        this.loader = loader;
    }

    /** Managers of the resource; visible to administrators and to the resource's own managers. */
    @PreAuthorize("@resourceAccess.canManage(#resourceId)")
    @Transactional(readOnly = true)
    public List<ManagerResponse> list(UUID resourceId) {
        return assignments.findManagers(resourceId).stream().map(ManagerResponse::from).toList();
    }

    /** Active RESOURCE_MANAGER members who could still be assigned to the resource. */
    @PreAuthorize("@resourceAccess.isAdminOfOwner(#resourceId)")
    @Transactional(readOnly = true)
    public PageResponse<MemberResponse> eligibleManagers(UUID resourceId, int page, int size) {
        Resource resource = loader.require(resourceId);
        return PageResponse.of(assignments.findEligible(resource.getOrganizationId(), resourceId,
                PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), MAX_PAGE_SIZE))), MemberResponse::from);
    }

    static final int MAX_PAGE_SIZE = 100;

    @PreAuthorize("@resourceAccess.isAdminOfOwner(#resourceId)")
    @Transactional
    public ManagerResponse assign(UUID resourceId, UUID userId) {
        Resource resource = loader.requireForUpdate(resourceId);
        OrganizationMember member = members.findInOrganization(resource.getOrganizationId(), userId)
                .orElseThrow(() -> new NotFoundException("That user is not a member of this organization."));
        if (member.getStatus() != MembershipStatus.ACTIVE) {
            throw new BusinessRuleException("That member is inactive and cannot be assigned.");
        }
        if (member.getRole() != Role.RESOURCE_MANAGER) {
            throw new BusinessRuleException("Only members with the RESOURCE_MANAGER role can be assigned to a resource.");
        }
        if (assignments.existsByResourceIdAndUserId(resourceId, userId)) {
            throw new ConflictException("That member already manages this resource.");
        }
        UUID assignedBy = organizationAccess.currentUserId()
                .orElseThrow(() -> new AccessDeniedException("Authentication required."));
        ManagerAssignment saved = assignments.saveAndFlush(
                new ManagerAssignment(resource.getOrganizationId(), resourceId, userId, assignedBy));
        return ManagerResponse.from(new ManagerRow(userId, member.getUser().getFullName(), member.getUser().getEmail(),
                member.getRole(), member.getStatus(), saved.getCreatedAt()));
    }

    @PreAuthorize("@resourceAccess.isAdminOfOwner(#resourceId)")
    @Transactional
    public void remove(UUID resourceId, UUID userId) {
        loader.requireForUpdate(resourceId);
        if (assignments.deleteAssignment(resourceId, userId) == 0) {
            throw new NotFoundException("That member is not assigned to this resource.");
        }
    }

    /** Resources assigned to one member of the organization, for administrators. */
    @PreAuthorize("@orgAccess.isAdmin(#organizationId)")
    @Transactional(readOnly = true)
    public List<ResourceResponse> assignedResources(UUID organizationId, UUID userId) {
        return assignments.findAssignedResources(organizationId, userId).stream()
                .map(resource -> ResourceResponse.from(resource, true)).toList();
    }
}
