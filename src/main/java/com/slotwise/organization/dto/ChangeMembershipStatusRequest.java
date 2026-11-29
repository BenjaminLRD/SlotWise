package com.slotwise.organization.dto;

import com.slotwise.organization.MembershipStatus;

import jakarta.validation.constraints.NotNull;

public record ChangeMembershipStatusRequest(@NotNull MembershipStatus status) {
}
