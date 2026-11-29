package com.slotwise.resource;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;

import com.slotwise.common.exception.BadRequestException;
import com.slotwise.common.exception.BusinessRuleException;

/** Parses client date-times for a resource, resolving local times in the resource's own time zone. */
public final class ZonedInput {

    private ZonedInput() {
    }

    /**
     * With an offset or {@code Z}, the text is an exact instant. Without one it is a local date-time in
     * {@code zone}: a time inside a daylight-saving gap does not exist and is rejected; an ambiguous time (the
     * hour repeated in autumn) means its first occurrence. Clients that need the second occurrence send an offset.
     */
    public static Instant parse(String text, ZoneId zone) {
        String value = text.strip();
        try {
            return OffsetDateTime.parse(value).toInstant();
        } catch (DateTimeParseException notAnOffsetTime) {
            // fall through to local date-time
        }
        LocalDateTime local;
        try {
            local = LocalDateTime.parse(value);
        } catch (DateTimeParseException ex) {
            throw new BadRequestException("'" + value + "' is not a valid ISO-8601 date-time (e.g. 2026-03-10T12:00).");
        }
        if (zone.getRules().getValidOffsets(local).isEmpty()) {
            throw new BusinessRuleException(local + " does not exist in " + zone
                    + " (daylight-saving transition); choose another time.");
        }
        return ZonedDateTime.ofLocal(local, zone, null).toInstant();
    }
}
