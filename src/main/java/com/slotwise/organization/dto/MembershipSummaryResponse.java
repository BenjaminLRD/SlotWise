package com.slotwise.organization.dto;

import java.util.UUID;

import com.slotwise.organization.MembershipStatus;
import com.slotwise.organization.OrganizationMember;
import com.slotwise.organization.Role;

/** One of the caller's own memberships. */
public record MembershipSummaryResponse(UUID organizationId, String organizationName, String organizationSlug,
        Role role, MembershipStatus status) {

    public static MembershipSummaryResponse from(OrganizationMember member) {
        return new MembershipSummaryResponse(member.getOrganization().getId(), member.getOrganization().getName(),
                member.getOrganization().getSlug(), member.getRole(), member.getStatus());
    }
}
