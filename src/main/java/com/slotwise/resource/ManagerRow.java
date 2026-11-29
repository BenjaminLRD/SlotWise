package com.slotwise.resource;

import java.time.Instant;
import java.util.UUID;

import com.slotwise.organization.MembershipStatus;
import com.slotwise.organization.Role;

/** Query projection: an assignment joined with the manager's account and current organization membership. */
public record ManagerRow(UUID userId, String fullName, String email, Role role, MembershipStatus membershipStatus,
        Instant assignedAt) {
}
