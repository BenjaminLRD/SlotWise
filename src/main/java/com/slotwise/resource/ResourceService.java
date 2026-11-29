package com.slotwise.resource;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.slotwise.common.exception.ConflictException;
import com.slotwise.common.web.PageResponse;
import com.slotwise.organization.MembershipStatus;
import com.slotwise.organization.OrganizationAccess;
import com.slotwise.organization.OrganizationMember;
import com.slotwise.organization.OrganizationMemberRepository;
import com.slotwise.organization.OrganizationStatus;
import com.slotwise.organization.Role;
import com.slotwise.resource.dto.CreateResourceRequest;
import com.slotwise.resource.dto.ResourceResponse;
import com.slotwise.resource.dto.UpdateResourceRequest;

import jakarta.persistence.criteria.Predicate;

/**
 * Resource administration and discovery.
 *
 * <p>Permissions: creating, deactivating and reactivating resources is for organization administrators.
 * Editing details and switching between ACTIVE and UNDER_MAINTENANCE is for administrators and for the
 * RESOURCE_MANAGERs assigned to that resource. Browsing is for every active member, who never see INACTIVE
 * resources unless they manage them.
 */
@Service
public class ResourceService {

    private static final int MAX_PAGE_SIZE = 100;

    private final ResourceRepository resources;
    private final OrganizationMemberRepository memberships;
    private final ManagerAssignmentRepository assignments;
    private final OrganizationAccess organizationAccess;
    private final ResourceAccess resourceAccess;
    private final ResourceLoader loader;

    ResourceService(ResourceRepository resources, OrganizationMemberRepository memberships,
            ManagerAssignmentRepository assignments, OrganizationAccess organizationAccess,
            ResourceAccess resourceAccess, ResourceLoader loader) {
        this.resources = resources;
        this.memberships = memberships;
        this.assignments = assignments;
        this.organizationAccess = organizationAccess;
        this.resourceAccess = resourceAccess;
        this.loader = loader;
    }

    @PreAuthorize("@orgAccess.isAdmin(#organizationId)")
    @Transactional
    public ResourceResponse create(UUID organizationId, CreateResourceRequest request) {
        String name = request.name().strip();
        if (resources.existsByOrganizationIdAndNameIgnoreCase(organizationId, name)) {
            throw new ConflictException(NAME_TAKEN);
        }
        Resource resource = new Resource(organizationId, name, blankToNull(request.description()),
                normalizeCategory(request.category()), blankToNull(request.location()), request.capacity(),
                request.timeZone());
        return ResourceResponse.from(resources.saveAndFlush(resource), true);
    }

    @PreAuthorize("@resourceAccess.isMemberOfOwner(#resourceId)")
    @Transactional(readOnly = true)
    public ResourceResponse get(UUID resourceId) {
        Resource resource = loader.requireVisible(resourceId);
        return ResourceResponse.from(resource, resourceAccess.canManage(resourceId));
    }

    /**
     * Browses resources in the organizations where the caller is an active member. The caller's memberships
     * decide the scope and visibility; the filters only narrow it.
     */
    @Transactional(readOnly = true)
    public PageResponse<ResourceResponse> search(ResourceSearch criteria, int page, int size) {
        UUID userId = organizationAccess.currentUserId()
                .orElseThrow(() -> new AccessDeniedException("Authentication required."));

        Set<UUID> memberOrganizations = new HashSet<>();
        Set<UUID> administeredOrganizations = new HashSet<>();
        for (OrganizationMember member : memberships.findAllByUser(userId)) {
            if (member.getStatus() == MembershipStatus.ACTIVE
                    && member.getOrganization().getStatus() == OrganizationStatus.ACTIVE) {
                memberOrganizations.add(member.getOrganization().getId());
                if (member.getRole() == Role.ADMIN) {
                    administeredOrganizations.add(member.getOrganization().getId());
                }
            }
        }
        if (criteria.organizationId() != null && !memberOrganizations.contains(criteria.organizationId())) {
            throw new AccessDeniedException("Not a member of this organization.");
        }
        Set<UUID> assigned = new HashSet<>(assignments.findEffectiveResourceIds(userId));

        Specification<Resource> spec = (root, query, cb) -> {
            if (memberOrganizations.isEmpty()) {
                return cb.disjunction();
            }
            List<Predicate> all = new ArrayList<>();
            all.add(criteria.organizationId() != null
                    ? cb.equal(root.get("organizationId"), criteria.organizationId())
                    : root.get("organizationId").in(memberOrganizations));

            List<Predicate> manageable = new ArrayList<>();
            if (!administeredOrganizations.isEmpty()) {
                manageable.add(root.get("organizationId").in(administeredOrganizations));
            }
            if (!assigned.isEmpty()) {
                manageable.add(root.get("id").in(assigned));
            }
            Predicate canManage = manageable.isEmpty() ? cb.disjunction() : cb.or(manageable.toArray(Predicate[]::new));
            // Hidden unless INACTIVE is allowed for managers of that resource.
            all.add(cb.or(cb.notEqual(root.get("status"), ResourceStatus.INACTIVE), canManage));
            if (criteria.manageableOnly()) {
                all.add(canManage);
            }
            if (criteria.category() != null && !criteria.category().isBlank()) {
                all.add(cb.equal(cb.lower(root.<String>get("category")), criteria.category().strip().toLowerCase()));
            }
            if (criteria.location() != null && !criteria.location().isBlank()) {
                String pattern = "%" + escapeLike(criteria.location().strip().toLowerCase()) + "%";
                all.add(cb.like(cb.lower(root.<String>get("location")), pattern, '\\'));
            }
            if (criteria.minCapacity() != null) {
                all.add(cb.greaterThanOrEqualTo(root.<Integer>get("capacity"), criteria.minCapacity()));
            }
            if (criteria.status() != null) {
                all.add(cb.equal(root.get("status"), criteria.status()));
            }
            return cb.and(all.toArray(Predicate[]::new));
        };

        PageRequest pageable = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), MAX_PAGE_SIZE),
                Sort.by(Sort.Order.asc("name").ignoreCase(), Sort.Order.asc("id")));
        Page<Resource> result = resources.findAll(spec, pageable);
        return PageResponse.of(result, resource -> ResourceResponse.from(resource,
                administeredOrganizations.contains(resource.getOrganizationId()) || assigned.contains(resource.getId())));
    }

    @PreAuthorize("@orgAccess.isMember(#organizationId)")
    @Transactional(readOnly = true)
    public List<String> categories(UUID organizationId) {
        return resources.findCategories(organizationId);
    }

    @PreAuthorize("@resourceAccess.canManage(#resourceId)")
    @Transactional
    public ResourceResponse update(UUID resourceId, UpdateResourceRequest request) {
        Resource resource = loader.require(resourceId);
        if (request.name() != null) {
            String name = request.name().strip();
            if (resources.existsByOrganizationIdAndNameIgnoreCaseAndIdNot(resource.getOrganizationId(), name,
                    resourceId)) {
                throw new ConflictException(NAME_TAKEN);
            }
            resource.rename(name);
        }
        if (request.description() != null) {
            resource.changeDescription(blankToNull(request.description()));
        }
        if (request.category() != null) {
            resource.changeCategory(normalizeCategory(request.category()));
        }
        if (request.location() != null) {
            resource.changeLocation(blankToNull(request.location()));
        }
        if (request.capacity() != null) {
            resource.changeCapacity(request.capacity());
        }
        if (request.timeZone() != null) {
            resource.changeTimeZone(request.timeZone());
        }
        return ResourceResponse.from(resources.saveAndFlush(resource), true);
    }

    /**
     * Managers may switch an active resource between ACTIVE and UNDER_MAINTENANCE. Deactivating (INACTIVE) and
     * reactivating an inactive resource is reserved for administrators.
     */
    @PreAuthorize("@resourceAccess.canManage(#resourceId)")
    @Transactional
    public ResourceResponse changeStatus(UUID resourceId, ResourceStatus newStatus) {
        Resource resource = loader.require(resourceId);
        boolean touchesInactive = newStatus == ResourceStatus.INACTIVE || resource.getStatus() == ResourceStatus.INACTIVE;
        if (touchesInactive && !resourceAccess.isAdminOfOwner(resourceId)) {
            throw new AccessDeniedException("Only administrators can deactivate or reactivate resources.");
        }
        resource.changeStatus(newStatus);
        return ResourceResponse.from(resources.saveAndFlush(resource), true);
    }

    private static final String NAME_TAKEN = "A resource with that name already exists in this organization.";

    static String normalizeCategory(String category) {
        return category.strip().replaceAll("\\s+", " ");
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static String escapeLike(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
