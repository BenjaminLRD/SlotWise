package com.slotwise.resource.dto;

import java.util.UUID;

import jakarta.validation.constraints.NotNull;

public record AssignManagerRequest(@NotNull UUID userId) {
}
