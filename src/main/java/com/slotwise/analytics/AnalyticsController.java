package com.slotwise.analytics;

import java.io.IOException;
import java.io.Writer;
import java.util.UUID;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.slotwise.analytics.AnalyticsService.ExportSink;
import com.slotwise.analytics.dto.AnalyticsDtos.MaintenanceReport;
import com.slotwise.analytics.dto.AnalyticsDtos.Overview;
import com.slotwise.analytics.dto.AnalyticsDtos.ReservationReport;
import com.slotwise.analytics.dto.AnalyticsDtos.UtilizationReport;
import com.slotwise.analytics.dto.AnalyticsDtos.WaitlistReport;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Thin: binds the query parameters (period, from, to, zone, resourceId, category) and delegates. Authorization and
 * scope are decided in {@link AnalyticsService}. All endpoints are GET and read-only.
 */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "Analytics", description = "Read-only usage reports. Common parameters: period=TODAY|LAST_7_DAYS|LAST_30_DAYS|"
        + "THIS_MONTH|PREVIOUS_MONTH|CUSTOM, from/to (ISO dates, custom only, at most 366 days), zone (IANA, reference for "
        + "relative periods), resourceId, category.")
class AnalyticsController {

    private final AnalyticsService analytics;

    AnalyticsController(AnalyticsService analytics) {
        this.analytics = analytics;
    }

    // ---- organization (administrators) ----------------------------------------------------------------

    @Operation(summary = "Organization overview (administrators)")
    @GetMapping("/organizations/{organizationId}/analytics/overview")
    Overview orgOverview(@PathVariable UUID organizationId, @ModelAttribute AnalyticsQuery query) {
        return analytics.orgOverview(organizationId, query);
    }

    @Operation(summary = "Reservation metrics: counts, cancellation rate, hours, groupings, peaks (administrators)")
    @GetMapping("/organizations/{organizationId}/analytics/reservations")
    ReservationReport orgReservations(@PathVariable UUID organizationId, @ModelAttribute AnalyticsQuery query) {
        return analytics.orgReservations(organizationId, query);
    }

    @Operation(summary = "Utilization by resource, category and day (administrators)")
    @GetMapping("/organizations/{organizationId}/analytics/utilization")
    UtilizationReport orgUtilization(@PathVariable UUID organizationId, @ModelAttribute AnalyticsQuery query) {
        return analytics.orgUtilization(organizationId, query);
    }

    @Operation(summary = "Waitlist conversion and timing (administrators)")
    @GetMapping("/organizations/{organizationId}/analytics/waitlists")
    WaitlistReport orgWaitlists(@PathVariable UUID organizationId, @ModelAttribute AnalyticsQuery query) {
        return analytics.orgWaitlists(organizationId, query);
    }

    @Operation(summary = "Maintenance time by resource, category and month (administrators)")
    @GetMapping("/organizations/{organizationId}/analytics/maintenance")
    MaintenanceReport orgMaintenance(@PathVariable UUID organizationId, @ModelAttribute AnalyticsQuery query) {
        return analytics.orgMaintenance(organizationId, query);
    }

    @Operation(summary = "CSV: the period's bookings (no user data), administrators")
    @GetMapping("/organizations/{organizationId}/analytics/reservations.csv")
    void orgReservationsCsv(@PathVariable UUID organizationId, @ModelAttribute AnalyticsQuery query,
            HttpServletResponse response) {
        analytics.exportOrgReservations(organizationId, query, csv(response));
    }

    @Operation(summary = "CSV: daily utilization per resource, administrators")
    @GetMapping("/organizations/{organizationId}/analytics/utilization.csv")
    void orgUtilizationCsv(@PathVariable UUID organizationId, @ModelAttribute AnalyticsQuery query,
            HttpServletResponse response) {
        analytics.exportOrgUtilization(organizationId, query, csv(response));
    }

    // ---- managed resources (managers: only their assigned resources) -----------------------------------

    @Operation(summary = "Overview of the resources the caller manages (administrators: the whole organization)")
    @GetMapping("/organizations/{organizationId}/analytics/managed/overview")
    Overview managedOverview(@PathVariable UUID organizationId, @ModelAttribute AnalyticsQuery query) {
        return analytics.managedOverview(organizationId, query);
    }

    @GetMapping("/organizations/{organizationId}/analytics/managed/reservations")
    ReservationReport managedReservations(@PathVariable UUID organizationId, @ModelAttribute AnalyticsQuery query) {
        return analytics.managedReservations(organizationId, query);
    }

    @GetMapping("/organizations/{organizationId}/analytics/managed/utilization")
    UtilizationReport managedUtilization(@PathVariable UUID organizationId, @ModelAttribute AnalyticsQuery query) {
        return analytics.managedUtilization(organizationId, query);
    }

    @GetMapping("/organizations/{organizationId}/analytics/managed/waitlists")
    WaitlistReport managedWaitlists(@PathVariable UUID organizationId, @ModelAttribute AnalyticsQuery query) {
        return analytics.managedWaitlists(organizationId, query);
    }

    @GetMapping("/organizations/{organizationId}/analytics/managed/maintenance")
    MaintenanceReport managedMaintenance(@PathVariable UUID organizationId, @ModelAttribute AnalyticsQuery query) {
        return analytics.managedMaintenance(organizationId, query);
    }

    // ---- one resource (administrators and the resource's manager) ----------------------------------------

    @Operation(summary = "Resource overview: utilization, trend, peaks, maintenance, waitlist")
    @GetMapping("/resources/{resourceId}/analytics/overview")
    Overview resourceOverview(@PathVariable UUID resourceId, @ModelAttribute AnalyticsQuery query) {
        return analytics.resourceOverview(resourceId, query);
    }

    @GetMapping("/resources/{resourceId}/analytics/reservations")
    ReservationReport resourceReservations(@PathVariable UUID resourceId, @ModelAttribute AnalyticsQuery query) {
        return analytics.resourceReservations(resourceId, query);
    }

    @Operation(summary = "Resource utilization with the daily trend")
    @GetMapping("/resources/{resourceId}/analytics/utilization")
    UtilizationReport resourceUtilization(@PathVariable UUID resourceId, @ModelAttribute AnalyticsQuery query) {
        return analytics.resourceUtilization(resourceId, query);
    }

    @GetMapping("/resources/{resourceId}/analytics/waitlists")
    WaitlistReport resourceWaitlists(@PathVariable UUID resourceId, @ModelAttribute AnalyticsQuery query) {
        return analytics.resourceWaitlists(resourceId, query);
    }

    @GetMapping("/resources/{resourceId}/analytics/maintenance")
    MaintenanceReport resourceMaintenance(@PathVariable UUID resourceId, @ModelAttribute AnalyticsQuery query) {
        return analytics.resourceMaintenance(resourceId, query);
    }

    @Operation(summary = "CSV: the resource's bookings (no user data)")
    @GetMapping("/resources/{resourceId}/analytics/reservations.csv")
    void resourceReservationsCsv(@PathVariable UUID resourceId, @ModelAttribute AnalyticsQuery query,
            HttpServletResponse response) {
        analytics.exportResourceReservations(resourceId, query, csv(response));
    }

    @Operation(summary = "CSV: the resource's daily utilization")
    @GetMapping("/resources/{resourceId}/analytics/utilization.csv")
    void resourceUtilizationCsv(@PathVariable UUID resourceId, @ModelAttribute AnalyticsQuery query,
            HttpServletResponse response) {
        analytics.exportResourceUtilization(resourceId, query, csv(response));
    }

    /**
     * The headers are only set when the service opens the sink, which happens after authorization and validation:
     * a refused request still gets a normal problem document, not a half-written file.
     */
    private static ExportSink csv(HttpServletResponse response) {
        return filename -> open(response, filename);
    }

    private static Writer open(HttpServletResponse response, String filename) throws IOException {
        response.setContentType("text/csv");
        response.setCharacterEncoding("UTF-8");
        response.setHeader("Content-Disposition", "attachment; filename=\"" + filename + "\"");
        response.setHeader("Cache-Control", "no-store");
        return response.getWriter();
    }
}
