package com.slotwise.resource.dto;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

import com.slotwise.resource.ResourceStatus;

/**
 * Operating availability of a resource on one local date, before any reservations (none exist yet).
 * {@code unavailableReason} is null when {@code available} contains at least one interval.
 */
public record AvailabilityResponse(UUID resourceId, String resourceName, ResourceStatus resourceStatus,
        String timeZone, LocalDate date, DayOfWeek dayOfWeek, List<Window> operatingHours,
        List<MaintenanceNotice> maintenance, List<Window> reserved, List<Window> available,
        UnavailableReason unavailableReason) {

    public enum UnavailableReason {
        /** No operating hours are defined for this weekday. */
        CLOSED,
        /** The resource's status is UNDER_MAINTENANCE. */
        RESOURCE_UNDER_MAINTENANCE,
        /** Maintenance periods cover all operating hours of the day. */
        MAINTENANCE_PERIOD,
        /** Confirmed reservations cover whatever maintenance leaves free. */
        FULLY_BOOKED
    }

    /** An interval as local times in the resource's zone plus the exact instants it corresponds to. */
    public record Window(LocalTime start, LocalTime end, Instant startInstant, Instant endInstant) {
    }

    /** A maintenance period intersecting the date. {@code reason} is shown only to people who manage the resource. */
    public record MaintenanceNotice(Instant startsAt, Instant endsAt, LocalDateTime startsAtLocal,
            LocalDateTime endsAtLocal, String reason) {
    }
}
