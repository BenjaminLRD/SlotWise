package com.slotwise.organization;

import java.util.List;
import java.util.UUID;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.slotwise.common.exception.ConflictException;
import com.slotwise.common.exception.NotFoundException;
import com.slotwise.identity.UserRepository;
import com.slotwise.organization.dto.CreateOrganizationRequest;
import com.slotwise.organization.dto.MembershipSummaryResponse;
import com.slotwise.organization.dto.OrganizationResponse;
import com.slotwise.organization.dto.UpdateOrganizationRequest;

@Service
public class OrganizationService {

    private final OrganizationRepository organizations;
    private final OrganizationMemberRepository members;
    private final UserRepository users;
    private final OrganizationAccess access;

    public OrganizationService(OrganizationRepository organizations, OrganizationMemberRepository members,
            UserRepository users, OrganizationAccess access) {
        this.organizations = organizations;
        this.members = members;
        this.users = users;
        this.access = access;
    }

    /**
     * Creates an organization and makes {@code creatorId} its first administrator. Both rows are written in
     * one transaction: either the organization exists with its administrator, or nothing is stored.
     *
     * @param creatorId the authenticated user, taken from the security context by the caller
     */
    @Transactional
    public OrganizationResponse create(UUID creatorId, CreateOrganizationRequest request) {
        if (organizations.existsBySlug(request.slug())) {
            throw new ConflictException("That organization identifier is already taken.");
        }
        Organization organization = organizations.saveAndFlush(new Organization(request.name().strip(),
                request.slug(), blankToNull(request.description())));
        members.saveAndFlush(new OrganizationMember(organization, users.getReferenceById(creatorId), Role.ADMIN));
        return OrganizationResponse.from(organization, Role.ADMIN);
    }

    /** All of the user's own memberships (any status), for dashboards and profile pages. */
    @Transactional(readOnly = true)
    public List<MembershipSummaryResponse> listMemberships(UUID userId) {
        return members.findAllByUser(userId).stream().map(MembershipSummaryResponse::from).toList();
    }

    @PreAuthorize("@orgAccess.isMember(#organizationId)")
    @Transactional(readOnly = true)
    public OrganizationResponse get(UUID organizationId) {
        return OrganizationResponse.from(load(organizationId), access.activeRole(organizationId).orElseThrow());
    }

    @PreAuthorize("@orgAccess.isAdmin(#organizationId)")
    @Transactional
    public OrganizationResponse update(UUID organizationId, UpdateOrganizationRequest request) {
        Organization organization = load(organizationId);
        if (request.name() != null) {
            organization.rename(request.name().strip());
        }
        if (request.description() != null) {
            organization.changeDescription(blankToNull(request.description()));
        }
        return OrganizationResponse.from(organizations.saveAndFlush(organization), Role.ADMIN);
    }

    private Organization load(UUID organizationId) {
        return organizations.findById(organizationId).orElseThrow(() -> new NotFoundException("Organization not found."));
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
