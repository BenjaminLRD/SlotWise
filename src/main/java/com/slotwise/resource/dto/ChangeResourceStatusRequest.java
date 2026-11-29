package com.slotwise.resource.dto;

import com.slotwise.resource.ResourceStatus;

import jakarta.validation.constraints.NotNull;

public record ChangeResourceStatusRequest(@NotNull ResourceStatus status) {
}
