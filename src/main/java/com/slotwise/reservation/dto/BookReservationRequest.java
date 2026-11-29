package com.slotwise.reservation.dto;

import java.util.UUID;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * There is deliberately no user, organization or status field: the owner is the authenticated user and the
 * organization is the resource's. {@code start} and {@code end} are ISO-8601 date-times; with an offset or
 * {@code Z} they are exact instants, without one they are local to the resource's time zone (see the resource
 * documentation for daylight-saving behaviour). The interval is half-open.
 */
public record BookReservationRequest(
        @NotNull UUID resourceId,
        @NotBlank @Size(max = 40) String start,
        @NotBlank @Size(max = 40) String end) {
}
