package com.slotwise.analytics;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.slotwise.analytics.AnalyticsReports.Resolved;
import com.slotwise.analytics.AnalyticsRepository.Scope;
import com.slotwise.analytics.dto.AnalyticsDtos.Dashboard;
import com.slotwise.analytics.dto.AnalyticsDtos.MaintenanceReport;
import com.slotwise.analytics.dto.AnalyticsDtos.Overview;
import com.slotwise.analytics.dto.AnalyticsDtos.ReservationReport;
import com.slotwise.analytics.dto.AnalyticsDtos.UtilizationReport;
import com.slotwise.analytics.dto.AnalyticsDtos.WaitlistReport;
import com.slotwise.common.exception.NotFoundException;
import com.slotwise.organization.OrganizationAccess;
import com.slotwise.organization.OrganizationRepository;
import com.slotwise.resource.ManagerAssignmentRepository;
import com.slotwise.resource.Resource;
import com.slotwise.resource.ResourceRepository;

/**
 * The secured entry points of analytics. Each public method decides <em>who may see what</em> and derives the
 * scope of the query from database records, never from the request:
 *
 * <ul>
 *   <li><b>Organization reports</b> ({@code orgX}): organization ADMIN only; scope = the organization.</li>
 *   <li><b>Managed reports</b> ({@code managedX}): RESOURCE_MANAGER or ADMIN of the organization; a manager's scope is
 *       the resources they are <em>currently, effectively</em> assigned to (active membership, still a
 *       RESOURCE_MANAGER, active organization), an administrator's is the whole organization.</li>
 *   <li><b>Resource reports</b> ({@code resourceX}): organization ADMIN or the resource's assigned manager; the
 *       organization comes from the resource row.</li>
 * </ul>
 * A {@code resourceId} filter that is not inside the caller's scope is a 404, so a foreign id and an unknown one look
 * alike and can never return data. Everything is read-only.
 */
@Service
public class AnalyticsService {

    /** Opens the response body once a request has been authorized and validated; receives the file name. */
    @FunctionalInterface
    public interface ExportSink {
        Writer open(String filename) throws IOException;
    }

    private static final ZoneId UTC = ZoneId.of("UTC");

    private final AnalyticsReports reports;
    private final AnalyticsRepository repository;
    private final OrganizationAccess organizationAccess;
    private final ManagerAssignmentRepository assignments;
    private final ResourceRepository resources;
    private final OrganizationRepository organizations;

    AnalyticsService(AnalyticsReports reports, AnalyticsRepository repository, OrganizationAccess organizationAccess,
            ManagerAssignmentRepository assignments, ResourceRepository resources, OrganizationRepository organizations) {
        this.reports = reports;
        this.repository = repository;
        this.organizationAccess = organizationAccess;
        this.assignments = assignments;
        this.resources = resources;
        this.organizations = organizations;
    }

    // ---- organization (administrators) ---------------------------------------------------------------

    @PreAuthorize("@orgAccess.isAdmin(#organizationId)")
    @Transactional(readOnly = true)
    public Overview orgOverview(UUID organizationId, AnalyticsQuery query) {
        return reports.overview(resolve(orgScope(organizationId, query), query, UTC), "ORGANIZATION");
    }

    @PreAuthorize("@orgAccess.isAdmin(#organizationId)")
    @Transactional(readOnly = true)
    public ReservationReport orgReservations(UUID organizationId, AnalyticsQuery query) {
        return reports.reservations(resolve(orgScope(organizationId, query), query, UTC));
    }

    @PreAuthorize("@orgAccess.isAdmin(#organizationId)")
    @Transactional(readOnly = true)
    public UtilizationReport orgUtilization(UUID organizationId, AnalyticsQuery query) {
        return reports.utilization(resolve(orgScope(organizationId, query), query, UTC));
    }

    @PreAuthorize("@orgAccess.isAdmin(#organizationId)")
    @Transactional(readOnly = true)
    public WaitlistReport orgWaitlists(UUID organizationId, AnalyticsQuery query) {
        return reports.waitlists(resolve(orgScope(organizationId, query), query, UTC));
    }

    @PreAuthorize("@orgAccess.isAdmin(#organizationId)")
    @Transactional(readOnly = true)
    public MaintenanceReport orgMaintenance(UUID organizationId, AnalyticsQuery query) {
        return reports.maintenance(resolve(orgScope(organizationId, query), query, UTC));
    }

    // ---- managed resources (managers; administrators see everything) ---------------------------------

    @PreAuthorize("@orgAccess.isResourceManager(#organizationId)")
    @Transactional(readOnly = true)
    public Overview managedOverview(UUID organizationId, AnalyticsQuery query) {
        return reports.overview(resolve(managedScope(organizationId, query), query, UTC),
                organizationAccess.isAdmin(organizationId) ? "ORGANIZATION" : "MANAGED_RESOURCES");
    }

    @PreAuthorize("@orgAccess.isResourceManager(#organizationId)")
    @Transactional(readOnly = true)
    public ReservationReport managedReservations(UUID organizationId, AnalyticsQuery query) {
        return reports.reservations(resolve(managedScope(organizationId, query), query, UTC));
    }

    @PreAuthorize("@orgAccess.isResourceManager(#organizationId)")
    @Transactional(readOnly = true)
    public UtilizationReport managedUtilization(UUID organizationId, AnalyticsQuery query) {
        return reports.utilization(resolve(managedScope(organizationId, query), query, UTC));
    }

    @PreAuthorize("@orgAccess.isResourceManager(#organizationId)")
    @Transactional(readOnly = true)
    public WaitlistReport managedWaitlists(UUID organizationId, AnalyticsQuery query) {
        return reports.waitlists(resolve(managedScope(organizationId, query), query, UTC));
    }

    @PreAuthorize("@orgAccess.isResourceManager(#organizationId)")
    @Transactional(readOnly = true)
    public MaintenanceReport managedMaintenance(UUID organizationId, AnalyticsQuery query) {
        return reports.maintenance(resolve(managedScope(organizationId, query), query, UTC));
    }

    // ---- one resource ---------------------------------------------------------------------------------

    @PreAuthorize("@resourceAccess.canManage(#resourceId)")
    @Transactional(readOnly = true)
    public Overview resourceOverview(UUID resourceId, AnalyticsQuery query) {
        return withResource(resourceId, query, (resolved) -> reports.overview(resolved, "RESOURCE"));
    }

    @PreAuthorize("@resourceAccess.canManage(#resourceId)")
    @Transactional(readOnly = true)
    public ReservationReport resourceReservations(UUID resourceId, AnalyticsQuery query) {
        return withResource(resourceId, query, reports::reservations);
    }

    @PreAuthorize("@resourceAccess.canManage(#resourceId)")
    @Transactional(readOnly = true)
    public UtilizationReport resourceUtilization(UUID resourceId, AnalyticsQuery query) {
        return withResource(resourceId, query, reports::utilization);
    }

    @PreAuthorize("@resourceAccess.canManage(#resourceId)")
    @Transactional(readOnly = true)
    public WaitlistReport resourceWaitlists(UUID resourceId, AnalyticsQuery query) {
        return withResource(resourceId, query, reports::waitlists);
    }

    @PreAuthorize("@resourceAccess.canManage(#resourceId)")
    @Transactional(readOnly = true)
    public MaintenanceReport resourceMaintenance(UUID resourceId, AnalyticsQuery query) {
        return withResource(resourceId, query, reports::maintenance);
    }

    // ---- dashboards (everything a page shows, computed once) ----------------------------------------

    @PreAuthorize("@orgAccess.isAdmin(#organizationId)")
    @Transactional(readOnly = true)
    public Dashboard orgDashboard(UUID organizationId, AnalyticsQuery query) {
        return reports.dashboard(resolve(orgScope(organizationId, query), query, UTC), "ORGANIZATION");
    }

    @PreAuthorize("@orgAccess.isResourceManager(#organizationId)")
    @Transactional(readOnly = true)
    public Dashboard managedDashboard(UUID organizationId, AnalyticsQuery query) {
        return reports.dashboard(resolve(managedScope(organizationId, query), query, UTC),
                organizationAccess.isAdmin(organizationId) ? "ORGANIZATION" : "MANAGED_RESOURCES");
    }

    @PreAuthorize("@resourceAccess.canManage(#resourceId)")
    @Transactional(readOnly = true)
    public Dashboard resourceDashboard(UUID resourceId, AnalyticsQuery query) {
        return withResource(resourceId, query, resolved -> reports.dashboard(resolved, "RESOURCE"));
    }

    // ---- CSV export (same authorization, same filters, streamed) --------------------------------------

    @PreAuthorize("@orgAccess.isAdmin(#organizationId)")
    @Transactional(readOnly = true)
    public void exportOrgReservations(UUID organizationId, AnalyticsQuery query, ExportSink sink) {
        Resolved resolved = resolve(orgScope(organizationId, query), query, UTC);
        writeReservations(resolved, "reservations-" + organizationSlug(organizationId), sink);
    }

    @PreAuthorize("@orgAccess.isAdmin(#organizationId)")
    @Transactional(readOnly = true)
    public void exportOrgUtilization(UUID organizationId, AnalyticsQuery query, ExportSink sink) {
        Resolved resolved = resolve(orgScope(organizationId, query), query, UTC);
        writeUtilization(resolved, "utilization-" + organizationSlug(organizationId), sink);
    }

    @PreAuthorize("@resourceAccess.canManage(#resourceId)")
    @Transactional(readOnly = true)
    public void exportResourceReservations(UUID resourceId, AnalyticsQuery query, ExportSink sink) {
        withResource(resourceId, query, resolved -> {
            writeReservations(resolved, "reservations-resource-" + shortId(resourceId), sink);
            return null;
        });
    }

    @PreAuthorize("@resourceAccess.canManage(#resourceId)")
    @Transactional(readOnly = true)
    public void exportResourceUtilization(UUID resourceId, AnalyticsQuery query, ExportSink sink) {
        withResource(resourceId, query, resolved -> {
            writeUtilization(resolved, "utilization-resource-" + shortId(resourceId), sink);
            return null;
        });
    }

    private void writeReservations(Resolved resolved, String label, ExportSink sink) {
        try (Writer writer = sink.open(fileName(label, resolved))) {
            CsvWriter csv = new CsvWriter(writer);
            csv.textRow("reservation_id", "resource", "category", "status", "starts_local", "ends_local", "time_zone",
                    "duration_minutes");
            repository.streamReservations(resolved.scope(), resolved.range(), row -> {
                try {
                    csv.row(row.id(), row.resource(), row.category(), row.status(), row.startsLocal(), row.endsLocal(),
                            row.timeZone(), row.durationMinutes());
                } catch (IOException ex) {
                    throw new UncheckedIOException(ex);
                }
            });
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    private void writeUtilization(Resolved resolved, String label, ExportSink sink) {
        try (Writer writer = sink.open(fileName(label, resolved))) {
            CsvWriter csv = new CsvWriter(writer);
            csv.textRow("resource", "category", "time_zone", "date", "operating_hours", "maintenance_hours",
                    "usable_hours", "reserved_hours", "utilization_percent");
            repository.streamDaily(resolved.scope(), resolved.range(), row -> {
                double usable = row.operatingSeconds() - row.maintenanceSeconds();
                double reserved = row.reservedSeconds() - row.reservedInMaintenanceSeconds();
                try {
                    csv.row(row.name(), row.category(), row.timeZone(), row.date(), Ratios.hours(row.operatingSeconds()),
                            Ratios.hours(row.maintenanceSeconds()), Ratios.hours(usable), Ratios.hours(reserved),
                            Ratios.percent(reserved, usable)); // empty cell when there is no usable time
                } catch (IOException ex) {
                    throw new UncheckedIOException(ex);
                }
            });
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    private static String fileName(String label, Resolved resolved) {
        return "slotwise-" + label + "-" + resolved.range().from() + "_to_" + resolved.range().to() + ".csv";
    }

    // ---- scopes --------------------------------------------------------------------------------------

    private Resolved resolve(Scope base, AnalyticsQuery query, ZoneId defaultZone) {
        return reports.resolve(query, base, defaultZone);
    }

    /** The whole organization, optionally one of its resources. */
    private Scope orgScope(UUID organizationId, AnalyticsQuery query) {
        requireInOrganization(organizationId, query.resourceId());
        return new Scope(organizationId, null, query.resourceId(), null);
    }

    /** An administrator: the organization. A manager: only the resources they are effectively assigned to. */
    private Scope managedScope(UUID organizationId, AnalyticsQuery query) {
        if (organizationAccess.isAdmin(organizationId)) {
            requireInOrganization(organizationId, query.resourceId());
            return new Scope(organizationId, null, query.resourceId(), null);
        }
        UUID caller = organizationAccess.currentUserId()
                .orElseThrow(() -> new AccessDeniedException("Authentication required."));
        List<UUID> assigned = assignments.findEffectiveResourceIds(caller);
        if (query.resourceId() != null && !assigned.contains(query.resourceId())) {
            throw new NotFoundException("Resource not found.");
        }
        // The id list can contain resources of other organizations (a user may manage in several); the query's
        // organization condition removes them.
        return new Scope(organizationId, List.copyOf(assigned), query.resourceId(), null);
    }

    private void requireInOrganization(UUID organizationId, UUID resourceId) {
        if (resourceId != null && resources.findById(resourceId)
                .filter(resource -> resource.getOrganizationId().equals(organizationId)).isEmpty()) {
            throw new NotFoundException("Resource not found.");
        }
    }

    private <T> T withResource(UUID resourceId, AnalyticsQuery query, Function<Resolved, T> action) {
        Resource resource = resources.findById(resourceId).orElseThrow(() -> new NotFoundException("Resource not found."));
        AnalyticsQuery fixed = new AnalyticsQuery(query.period(), query.from(), query.to(), query.zone(), null, null);
        Resolved resolved = resolve(new Scope(resource.getOrganizationId(), null, resourceId, null), fixed,
                ZoneId.of(resource.getTimeZone()));
        return action.apply(resolved);
    }

    private String organizationSlug(UUID organizationId) {
        return organizations.findById(organizationId).map(o -> o.getSlug()).orElse("organization");
    }

    private static String shortId(UUID id) {
        return id.toString().substring(0, 8);
    }
}
