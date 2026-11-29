package com.slotwise.resource.dto;

import java.time.Instant;
import java.util.UUID;

import com.slotwise.organization.MembershipStatus;
import com.slotwise.organization.Role;
import com.slotwise.resource.ManagerRow;

/**
 * An assigned manager. {@code effective} is false when the member was deactivated or is no longer a
 * RESOURCE_MANAGER: the assignment row remains but grants nothing.
 */
public record ManagerResponse(UUID userId, String fullName, String email, Role role,
        MembershipStatus membershipStatus, boolean effective, Instant assignedAt) {

    public static ManagerResponse from(ManagerRow row) {
        boolean effective = row.role() == Role.RESOURCE_MANAGER && row.membershipStatus() == MembershipStatus.ACTIVE;
        return new ManagerResponse(row.userId(), row.fullName(), row.email(), row.role(), row.membershipStatus(),
                effective, row.assignedAt());
    }
}
