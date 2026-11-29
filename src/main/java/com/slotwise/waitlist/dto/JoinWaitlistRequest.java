package com.slotwise.waitlist.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * The interval to wait for. Same conventions as a booking request: ISO-8601 date-times, with an offset or
 * {@code Z} they are exact instants, without one they are local to the resource's time zone. Half-open. There is
 * deliberately no user, organization or status field: the user is the authenticated caller.
 */
public record JoinWaitlistRequest(
        @NotBlank @Size(max = 40) String start,
        @NotBlank @Size(max = 40) String end) {
}
