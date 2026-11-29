package com.slotwise.organization;

import java.util.Optional;
import java.util.UUID;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.slotwise.identity.AccountUserDetails;

/**
 * The one authorization oracle for organization-owned operations, published to SpEL as {@code @orgAccess}.
 *
 * <p>Usage in any module: {@code @PreAuthorize("@orgAccess.isAdmin(#organizationId)")} on a service method
 * whose parameter is named {@code organizationId}. The decision uses the authenticated user from the
 * security context and the <em>current</em> database state, never a role or id supplied by the client, and
 * never roles cached in the session. Non-members, inactive members and members of suspended
 * organizations are all denied identically.
 */
@Component("orgAccess")
public class OrganizationAccess {

    private final OrganizationMemberRepository members;

    OrganizationAccess(OrganizationMemberRepository members) {
        this.members = members;
    }

    /** Active membership in an active organization. */
    public boolean isMember(UUID organizationId) {
        return activeRole(organizationId).isPresent();
    }

    public boolean isResourceManager(UUID organizationId) {
        return hasRoleAtLeast(organizationId, Role.RESOURCE_MANAGER);
    }

    public boolean isAdmin(UUID organizationId) {
        return hasRoleAtLeast(organizationId, Role.ADMIN);
    }

    public boolean hasRoleAtLeast(UUID organizationId, Role required) {
        return activeRole(organizationId).filter(role -> role.isAtLeast(required)).isPresent();
    }

    /** The caller's effective role in the organization, empty when they have no privileges there. */
    @Transactional(readOnly = true)
    public Optional<Role> activeRole(UUID organizationId) {
        if (organizationId == null) {
            return Optional.empty();
        }
        return currentUserId().flatMap(userId -> members.findActiveRole(organizationId, userId));
    }

    public Optional<UUID> currentUserId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.isAuthenticated()
                && authentication.getPrincipal() instanceof AccountUserDetails principal) {
            return Optional.of(principal.id());
        }
        return Optional.empty();
    }
}
