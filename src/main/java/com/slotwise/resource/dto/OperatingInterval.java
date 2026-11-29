package com.slotwise.resource.dto;

import java.time.LocalTime;

import jakarta.validation.constraints.NotNull;

/** One opening interval in the resource's local time, half-open: open at {@code opensAt}, closed from {@code closesAt}. */
public record OperatingInterval(@NotNull LocalTime opensAt, @NotNull LocalTime closesAt) {
}
