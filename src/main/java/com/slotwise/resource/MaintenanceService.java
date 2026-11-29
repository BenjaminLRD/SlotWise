package com.slotwise.resource;

import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.slotwise.common.exception.BusinessRuleException;
import com.slotwise.common.exception.ConflictException;
import com.slotwise.common.exception.NotFoundException;
import com.slotwise.common.web.PageResponse;
import com.slotwise.organization.OrganizationAccess;
import com.slotwise.resource.dto.CreateMaintenanceRequest;
import com.slotwise.resource.dto.MaintenanceResponse;
import com.slotwise.resource.dto.UpdateMaintenanceRequest;

/**
 * Maintenance and closure periods, as half-open instant intervals {@code [start, end)}.
 *
 * <p>No two active periods of a resource may overlap. That is guaranteed by a PostgreSQL exclusion constraint;
 * this service additionally takes the resource's row lock and checks first, which serializes concurrent
 * writers and produces a clear 409 instead of relying on a constraint-violation error. Cancelling keeps the row
 * (history) but frees the time.
 */
@Service
public class MaintenanceService {

    static final String OVERLAP_MESSAGE = "That period overlaps another maintenance period of this resource.";

    private final MaintenanceRepository maintenance;
    private final ResourceLoader loader;
    private final OrganizationAccess organizationAccess;
    private final java.time.Clock clock;
    private final List<BlockedIntervalSource> reservationSources;

    MaintenanceService(MaintenanceRepository maintenance, ResourceLoader loader,
            OrganizationAccess organizationAccess, java.time.Clock clock, List<BlockedIntervalSource> reservationSources) {
        this.maintenance = maintenance;
        this.loader = loader;
        this.organizationAccess = organizationAccess;
        this.clock = clock;
        this.reservationSources = reservationSources;
    }

    @PreAuthorize("@resourceAccess.canManage(#resourceId)")
    @Transactional(readOnly = true)
    public PageResponse<MaintenanceResponse> list(UUID resourceId, boolean includeCancelled, int page, int size) {
        Resource resource = loader.require(resourceId);
        // newest first: a resource accumulates history, so the first page is the one people look for
        return PageResponse.of(maintenance.findPageForResource(resourceId, includeCancelled,
                PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), MAX_PAGE_SIZE))),
                period -> MaintenanceResponse.from(period, resource.getTimeZone()));
    }

    /** The next few active periods that have not ended yet (for the resource overview); never more than {@code limit}. */
    @PreAuthorize("@resourceAccess.canManage(#resourceId)")
    @Transactional(readOnly = true)
    public List<MaintenanceResponse> upcoming(UUID resourceId, int limit) {
        Resource resource = loader.require(resourceId);
        return maintenance.findUpcoming(resourceId, clock.instant(), PageRequest.of(0, Math.min(Math.max(limit, 1), MAX_PAGE_SIZE))).stream()
                .map(period -> MaintenanceResponse.from(period, resource.getTimeZone())).toList();
    }

    static final int MAX_PAGE_SIZE = 100;

    @PreAuthorize("@resourceAccess.canManage(#resourceId)")
    @Transactional
    public MaintenanceResponse create(UUID resourceId, CreateMaintenanceRequest request) {
        Resource resource = loader.requireForUpdate(resourceId);
        ZoneId zone = ZoneId.of(resource.getTimeZone());
        Instant start = ZonedInput.parse(request.start(), zone);
        Instant end = ZonedInput.parse(request.end(), zone);
        requireValidInterval(start, end);
        requireNoOverlap(resourceId, start, end, UUID.randomUUID());
        requireNoReservationsInTheWay(resourceId, zone, new TimeInterval(start, end), null);

        UUID createdBy = organizationAccess.currentUserId()
                .orElseThrow(() -> new AccessDeniedException("Authentication required."));
        MaintenancePeriod period = new MaintenancePeriod(resourceId, start, end, request.reason().strip(), createdBy);
        return MaintenanceResponse.from(save(period), resource.getTimeZone());
    }

    @PreAuthorize("@resourceAccess.canManage(#resourceId)")
    @Transactional
    public MaintenanceResponse update(UUID resourceId, UUID maintenanceId, UpdateMaintenanceRequest request) {
        Resource resource = loader.requireForUpdate(resourceId);
        MaintenancePeriod period = find(resourceId, maintenanceId);
        if (period.isCancelled()) {
            throw new ConflictException("A cancelled maintenance period cannot be edited.");
        }
        ZoneId zone = ZoneId.of(resource.getTimeZone());
        Instant start = request.start() == null ? period.getStartsAt() : ZonedInput.parse(request.start(), zone);
        Instant end = request.end() == null ? period.getEndsAt() : ZonedInput.parse(request.end(), zone);
        requireValidInterval(start, end);
        requireNoOverlap(resourceId, start, end, maintenanceId);
        if (!start.equals(period.getStartsAt()) || !end.equals(period.getEndsAt())) {
            // only a change of time can put new reservations in the way; a new reason alone never fails
            requireNoReservationsInTheWay(resourceId, zone, new TimeInterval(start, end),
                    new TimeInterval(period.getStartsAt(), period.getEndsAt()));
        }

        period.reschedule(start, end);
        if (request.reason() != null) {
            period.changeReason(request.reason().strip());
        }
        return MaintenanceResponse.from(save(period), resource.getTimeZone());
    }

    /** Cancels (soft-deletes) the period; the time becomes free again and the record stays for history. */
    @PreAuthorize("@resourceAccess.canManage(#resourceId)")
    @Transactional
    public void cancel(UUID resourceId, UUID maintenanceId) {
        loader.requireForUpdate(resourceId);
        MaintenancePeriod period = find(resourceId, maintenanceId);
        if (period.isCancelled()) {
            throw new NotFoundException("Maintenance period not found.");
        }
        period.cancel(clock.instant());
        maintenance.saveAndFlush(period);
    }

    private MaintenancePeriod find(UUID resourceId, UUID maintenanceId) {
        return maintenance.findByIdAndResourceId(maintenanceId, resourceId)
                .orElseThrow(() -> new NotFoundException("Maintenance period not found."));
    }

    private MaintenancePeriod save(MaintenancePeriod period) {
        try {
            return maintenance.saveAndFlush(period);
        } catch (DataIntegrityViolationException ex) {
            // The exclusion constraint is the last line of defence against a race that got past the check.
            throw new ConflictException(OVERLAP_MESSAGE);
        }
    }

    private void requireValidInterval(Instant start, Instant end) {
        if (!end.isAfter(start)) {
            throw new BusinessRuleException("The end of a maintenance period must be after its start.");
        }
    }

    /**
     * Maintenance never cancels or moves a reservation, so it is refused when it would overlap reservations (confirmed
     * ones and waitlist offers on hold, which both occupy the resource) that have not ended yet. The caller holds the
     * resource row lock, the same lock booking, cancellation and waitlist promotion take first, so a booking cannot
     * slip in between this check and the commit: either it commits first and is found here, or it starts after the
     * maintenance exists and is refused by the booking rules.
     *
     * @param previous the period's current interval when editing: reservations that already overlapped it are not
     *                 "new" conflicts, so shrinking or reasoning about an existing period is never blocked by them
     */
    private void requireNoReservationsInTheWay(UUID resourceId, ZoneId zone, TimeInterval proposed, TimeInterval previous) {
        Instant now = clock.instant();
        List<TimeInterval> inTheWay = reservationSources.stream()
                .flatMap(source -> source.blockedIntervals(resourceId, proposed).stream())
                .filter(reservation -> reservation.end().isAfter(now))
                .filter(reservation -> previous == null || !reservation.overlaps(previous))
                .sorted(java.util.Comparator.comparing(TimeInterval::start).thenComparing(TimeInterval::end))
                .toList();
        if (inTheWay.isEmpty()) {
            return;
        }
        var shown = inTheWay.stream().limit(MAX_LISTED_CONFLICTS)
                .map(interval -> new MaintenanceConflictException.Conflict(interval.start(), interval.end(),
                        describe(interval, zone))).toList();
        String list = String.join(", ", shown.stream().map(MaintenanceConflictException.Conflict::label).toList());
        String more = inTheWay.size() > shown.size() ? " and " + (inTheWay.size() - shown.size()) + " more" : "";
        throw new MaintenanceConflictException("That period would overlap " + inTheWay.size() + " existing reservation"
                + (inTheWay.size() == 1 ? "" : "s") + " (" + list + more + "; times in " + zone.getId() + "). Reservations and held waitlist offers are never "
                + "cancelled by maintenance: choose a period that avoids them, or ask the bookers to cancel first (a held offer ends by itself).", inTheWay.size(), shown);
    }

    static final int MAX_LISTED_CONFLICTS = 5;

    private static final java.time.format.DateTimeFormatter DAY_AND_TIME = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final java.time.format.DateTimeFormatter TIME = java.time.format.DateTimeFormatter.ofPattern("HH:mm");

    /** "2031-05-14 10:00-11:00", or with both dates when the range crosses midnight, in the resource's own zone. */
    private static String describe(TimeInterval interval, ZoneId zone) {
        var start = interval.start().atZone(zone);
        var end = interval.end().atZone(zone);
        return DAY_AND_TIME.format(start) + "–" + (start.toLocalDate().equals(end.toLocalDate()) ? TIME.format(end) : DAY_AND_TIME.format(end));
    }

    private void requireNoOverlap(UUID resourceId, Instant start, Instant end, UUID excludedId) {
        if (maintenance.countOverlapping(resourceId, start, end, excludedId) > 0) {
            throw new ConflictException(OVERLAP_MESSAGE);
        }
    }
}
