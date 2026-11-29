package com.slotwise.organization.dto;

import com.slotwise.organization.Role;

import jakarta.validation.constraints.NotNull;

public record ChangeRoleRequest(@NotNull Role role) {
}
