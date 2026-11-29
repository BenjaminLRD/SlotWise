package com.slotwise.analytics;

import java.time.LocalDate;
import java.util.UUID;

import org.springframework.format.annotation.DateTimeFormat;

/**
 * What a caller may vary. Everything here is a filter <em>within</em> what the caller is already authorized to see:
 * the organization and the set of resources come from the authorization decision, never from this object.
 *
 * @param period     see {@link ReportPeriod}; null means CUSTOM when {@code from}/{@code to} are given, else the last 30 days
 * @param from       custom start date (inclusive)
 * @param to         custom end date (inclusive)
 * @param zone       IANA zone used only to decide what "today" is for relative periods (default UTC; a resource's own
 *                   zone for resource reports)
 * @param resourceId restrict an organization or manager report to one resource (404 if it is not in scope)
 * @param category   restrict to one category (case-insensitive)
 */
public record AnalyticsQuery(ReportPeriod period,
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, String zone, UUID resourceId, String category) {
}
