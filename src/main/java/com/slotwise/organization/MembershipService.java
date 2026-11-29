package com.slotwise.organization;

import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.slotwise.common.exception.BusinessRuleException;
import com.slotwise.common.exception.ConflictException;
import com.slotwise.common.exception.NotFoundException;
import com.slotwise.common.web.PageResponse;
import com.slotwise.identity.EmailNormalizer;
import com.slotwise.identity.User;
import com.slotwise.identity.UserRepository;
import com.slotwise.identity.UserStatus;
import com.slotwise.organization.dto.AddMemberRequest;
import com.slotwise.organization.dto.MemberResponse;

/**
 * Membership administration. Every method is restricted to administrators of {@code organizationId}, and
 * every lookup is scoped to that organization, so a user id from another organization simply "does not exist".
 *
 * <p>Mutations lock the organization row first, which serializes concurrent administrators and makes the
 * "keep at least one active administrator" rule race-free.
 */
@Service
public class MembershipService {

    static final String LAST_ADMIN_MESSAGE = "An organization must keep at least one active administrator.";

    private final OrganizationRepository organizations;
    private final OrganizationMemberRepository members;
    private final UserRepository users;

    public MembershipService(OrganizationRepository organizations, OrganizationMemberRepository members,
            UserRepository users) {
        this.organizations = organizations;
        this.members = members;
        this.users = users;
    }

    @PreAuthorize("@orgAccess.isAdmin(#organizationId)")
    @Transactional(readOnly = true)
    public PageResponse<MemberResponse> listMembers(UUID organizationId, int page, int size) {
        var result = members.findPageByOrganization(organizationId,
                PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), MAX_PAGE_SIZE)));
        return PageResponse.of(result, MemberResponse::from);
    }

    static final int MAX_PAGE_SIZE = 100;

    /** Adds an already registered user. This is not an invitation flow: no email is sent. */
    @PreAuthorize("@orgAccess.isAdmin(#organizationId)")
    @Transactional
    public MemberResponse addMember(UUID organizationId, AddMemberRequest request) {
        Organization organization = lockOrganization(organizationId);
        User user = users.findByEmail(EmailNormalizer.normalize(request.email()))
                .orElseThrow(() -> new NotFoundException("No registered user has that email address."));
        if (user.getStatus() != UserStatus.ACTIVE) {
            throw new BusinessRuleException("That account is disabled and cannot be added.");
        }
        if (members.existsByOrganizationIdAndUserId(organizationId, user.getId())) {
            throw new ConflictException("That user is already a member of this organization.");
        }
        return MemberResponse.from(members.saveAndFlush(new OrganizationMember(organization, user, request.role())));
    }

    @PreAuthorize("@orgAccess.isAdmin(#organizationId)")
    @Transactional
    public MemberResponse changeRole(UUID organizationId, UUID userId, Role newRole) {
        lockOrganization(organizationId);
        OrganizationMember member = findMember(organizationId, userId);
        if (newRole != Role.ADMIN) {
            requireAnotherActiveAdminIfNeeded(member);
        }
        member.changeRole(newRole);
        return MemberResponse.from(members.saveAndFlush(member));
    }

    @PreAuthorize("@orgAccess.isAdmin(#organizationId)")
    @Transactional
    public MemberResponse changeStatus(UUID organizationId, UUID userId, MembershipStatus newStatus) {
        lockOrganization(organizationId);
        OrganizationMember member = findMember(organizationId, userId);
        if (newStatus != MembershipStatus.ACTIVE) {
            requireAnotherActiveAdminIfNeeded(member);
        }
        member.changeStatus(newStatus);
        return MemberResponse.from(members.saveAndFlush(member));
    }

    @PreAuthorize("@orgAccess.isAdmin(#organizationId)")
    @Transactional
    public void remove(UUID organizationId, UUID userId) {
        lockOrganization(organizationId);
        OrganizationMember member = findMember(organizationId, userId);
        requireAnotherActiveAdminIfNeeded(member);
        members.delete(member);
    }

    /** Call only for operations that stop {@code member} from being an active administrator. */
    private void requireAnotherActiveAdminIfNeeded(OrganizationMember member) {
        if (member.isActiveAdmin()
                && members.countOtherActiveAdmins(member.getOrganization().getId(), member.getUser().getId()) == 0) {
            throw new BusinessRuleException(LAST_ADMIN_MESSAGE);
        }
    }

    private Organization lockOrganization(UUID organizationId) {
        return organizations.findByIdForUpdate(organizationId)
                .orElseThrow(() -> new NotFoundException("Organization not found."));
    }

    private OrganizationMember findMember(UUID organizationId, UUID userId) {
        return members.findInOrganization(organizationId, userId)
                .orElseThrow(() -> new NotFoundException("Member not found in this organization."));
    }
}
