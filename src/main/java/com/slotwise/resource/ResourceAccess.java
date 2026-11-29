package com.slotwise.resource;

import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.slotwise.organization.OrganizationAccess;
import com.slotwise.organization.Role;

/**
 * Authorization oracle for resource-owned operations, published to SpEL as {@code @resourceAccess}. It builds
 * on {@link OrganizationAccess}: the organization is derived from the <em>resource</em> (never taken from the
 * client), then the caller's current role there is read from the database.
 *
 * <p>Every method answers {@code false} for unknown resources and for callers without an active membership in
 * an active organization, so an unknown resource id and a foreign one are indistinguishable (both 403).
 *
 * <ul>
 *   <li>{@link #isMemberOfOwner}: any active member of the owning organization (the basis for viewing)</li>
 *   <li>{@link #canManage}: an ADMIN of the organization, or a RESOURCE_MANAGER <em>assigned</em> to this
 *       resource. A deactivated or demoted manager is not a RESOURCE_MANAGER any more, so the assignment is
 *       inert.</li>
 *   <li>{@link #isAdminOfOwner}: administrator-only operations (assignments, deactivation)</li>
 * </ul>
 */
@Component("resourceAccess")
public class ResourceAccess {

    private final ResourceRepository resources;
    private final ManagerAssignmentRepository assignments;
    private final OrganizationAccess organizations;

    ResourceAccess(ResourceRepository resources, ManagerAssignmentRepository assignments,
            OrganizationAccess organizations) {
        this.resources = resources;
        this.assignments = assignments;
        this.organizations = organizations;
    }

    public boolean isMemberOfOwner(UUID resourceId) {
        return roleIn(resourceId).isPresent();
    }

    public boolean isAdminOfOwner(UUID resourceId) {
        return roleIn(resourceId).filter(role -> role == Role.ADMIN).isPresent();
    }

    @Transactional(readOnly = true)
    public boolean canManage(UUID resourceId) {
        Optional<Role> role = roleIn(resourceId);
        if (role.isEmpty()) {
            return false;
        }
        if (role.get() == Role.ADMIN) {
            return true;
        }
        return role.get() == Role.RESOURCE_MANAGER
                && organizations.currentUserId()
                        .map(userId -> assignments.hasEffectiveAssignment(resourceId, userId)).orElse(false);
    }

    private Optional<Role> roleIn(UUID resourceId) {
        if (resourceId == null) {
            return Optional.empty();
        }
        return resources.findRef(resourceId).flatMap(ref -> organizations.activeRole(ref.organizationId()));
    }
}
