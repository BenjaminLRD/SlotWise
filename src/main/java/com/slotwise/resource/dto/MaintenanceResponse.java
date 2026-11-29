package com.slotwise.resource.dto;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.UUID;

import com.slotwise.resource.MaintenancePeriod;

/** A maintenance period as instants (UTC) and as local date-times in the resource's time zone. */
public record MaintenanceResponse(UUID id, UUID resourceId, Instant startsAt, Instant endsAt,
        LocalDateTime startsAtLocal, LocalDateTime endsAtLocal, String timeZone, String reason, UUID createdBy,
        Instant createdAt, Instant cancelledAt) {

    public static MaintenanceResponse from(MaintenancePeriod period, String timeZone) {
        ZoneId zone = ZoneId.of(timeZone);
        return new MaintenanceResponse(period.getId(), period.getResourceId(), period.getStartsAt(),
                period.getEndsAt(), LocalDateTime.ofInstant(period.getStartsAt(), zone),
                LocalDateTime.ofInstant(period.getEndsAt(), zone), timeZone, period.getReason(),
                period.getCreatedBy(), period.getCreatedAt(), period.getCancelledAt());
    }
}
