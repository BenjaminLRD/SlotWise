package com.slotwise.organization.dto;

import java.time.Instant;
import java.util.UUID;

import com.slotwise.organization.MembershipStatus;
import com.slotwise.organization.OrganizationMember;
import com.slotwise.organization.Role;

/** A member as shown to an organization administrator. */
public record MemberResponse(UUID userId, String fullName, String email, Role role, MembershipStatus status,
        Instant joinedAt) {

    public static MemberResponse from(OrganizationMember member) {
        return new MemberResponse(member.getUser().getId(), member.getUser().getFullName(),
                member.getUser().getEmail(), member.getRole(), member.getStatus(), member.getCreatedAt());
    }
}
