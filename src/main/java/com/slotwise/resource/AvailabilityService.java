package com.slotwise.resource;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.slotwise.common.exception.BadRequestException;
import com.slotwise.common.exception.BusinessRuleException;
import com.slotwise.resource.dto.AvailabilityResponse;
import com.slotwise.resource.dto.CalendarResponse;
import com.slotwise.resource.dto.AvailabilityResponse.MaintenanceNotice;
import com.slotwise.resource.dto.AvailabilityResponse.UnavailableReason;
import com.slotwise.resource.dto.AvailabilityResponse.Window;
import com.slotwise.resource.dto.OperatingInterval;

/**
 * Read-only operating availability of a resource on one local date:
 * <pre>
 *   weekly hours for that weekday  --(date + zone)-->  instants
 *       minus active maintenance periods
 *       =  available intervals
 * </pre>
 * Reservations do not exist yet. When they do, their time ranges are simply more {@link TimeInterval}s passed to
 * {@link AvailabilityCalculator#subtract} next to the maintenance intervals, so the schedule and maintenance
 * logic stays untouched.
 */
@Service
public class AvailabilityService {

    static final LocalDate EARLIEST_DATE = LocalDate.of(2000, 1, 1);
    static final LocalDate LATEST_DATE = LocalDate.of(2100, 12, 31);

    private final ScheduleRepository schedules;
    private final MaintenanceRepository maintenance;
    private final ResourceLoader loader;
    private final ResourceAccess access;
    private final List<BlockedIntervalSource> blockedSources;
    private final java.time.Clock clock;

    AvailabilityService(ScheduleRepository schedules, MaintenanceRepository maintenance, ResourceLoader loader,
            ResourceAccess access, List<BlockedIntervalSource> blockedSources, java.time.Clock clock) {
        this.schedules = schedules;
        this.maintenance = maintenance;
        this.loader = loader;
        this.access = access;
        this.blockedSources = blockedSources;
        this.clock = clock;
    }

    static final int MAX_CALENDAR_DAYS = 14;
    static final int DEFAULT_CALENDAR_DAYS = 7;

    /**
     * Availability over a range of local dates in ONE call, for the booking calendar. It runs the same three reads as a
     * single-date availability (weekly schedule, maintenance, reserved intervals), but once for the whole range, and
     * then builds every day with {@link CalendarBuilder}, which reuses {@link AvailabilityCalculator}: three queries for
     * a week instead of three per day, and nothing is loaded per reservation (only the intervals that intersect the range).
     *
     * @param from the first local date (resource zone); today in that zone when null
     * @param days number of days, 1 to {@value #MAX_CALENDAR_DAYS}; {@value #DEFAULT_CALENDAR_DAYS} when null
     */
    @PreAuthorize("@resourceAccess.isMemberOfOwner(#resourceId)")
    @Transactional(readOnly = true)
    public CalendarResponse calendar(UUID resourceId, LocalDate from, Integer days) {
        Resource resource = loader.requireVisible(resourceId);
        int count = days == null ? DEFAULT_CALENDAR_DAYS : days;
        if (count < 1 || count > MAX_CALENDAR_DAYS) {
            throw new BadRequestException("The calendar can show 1 to " + MAX_CALENDAR_DAYS + " days at a time.");
        }
        ZoneId zone = ZoneId.of(resource.getTimeZone());
        LocalDate first = from == null ? LocalDate.now(clock.withZone(zone)) : from;
        LocalDate last = first.plusDays(count - 1L);
        if (first.isBefore(EARLIEST_DATE) || last.isAfter(LATEST_DATE)) {
            throw new BadRequestException("The date must be between " + EARLIEST_DATE + " and " + LATEST_DATE + ".");
        }

        TimeInterval range = new TimeInterval(AvailabilityCalculator.dayWindow(first, zone).start(),
                AvailabilityCalculator.dayWindow(last, zone).end());
        Map<Integer, List<OperatingInterval>> hours = new HashMap<>();
        for (ScheduleEntry entry : schedules.findAllForResource(resourceId)) {
            hours.computeIfAbsent(entry.day().getValue(), k -> new ArrayList<>())
                    .add(new OperatingInterval(entry.getOpensAt(), entry.getClosesAt()));
        }
        boolean showReasons = access.canManage(resourceId);
        List<CalendarBuilder.Maintenance> periods = maintenance
                .findActiveIntersecting(resourceId, range.start(), range.end()).stream()
                .map(p -> new CalendarBuilder.Maintenance(p.interval(), showReasons ? p.getReason() : null)).toList();
        List<TimeInterval> reserved = blockedSources.stream()
                .flatMap(source -> source.blockedIntervals(resourceId, range).stream()).toList();

        List<CalendarResponse.Day> built = CalendarBuilder.build(first, count, zone, hours, periods, reserved,
                resource.getStatus() == ResourceStatus.ACTIVE);
        return new CalendarResponse(resourceId, resource.getName(), resource.getStatus(), resource.getTimeZone(), first,
                last, clock.instant(), built);
    }

    /**
     * Checks a requested interval against the weekly schedule and maintenance, using the same calculator as
     * {@link #availability}. Used by the reservation module before it books; performs no authorization of its own
     * and does not look at reservations (the database constraint is the authority on those).
     */
    @Transactional(readOnly = true)
    public SlotCheck checkSlot(UUID resourceId, TimeInterval requested, ZoneId zone) {
        LocalDate day = requested.start().atZone(zone).toLocalDate();
        List<OperatingInterval> hours = schedules.findForDay(resourceId, (short) day.getDayOfWeek().getValue())
                .stream().map(entry -> new OperatingInterval(entry.getOpensAt(), entry.getClosesAt())).toList();
        boolean inside = AvailabilityCalculator.operatingIntervals(day, zone, hours).stream()
                .anyMatch(open -> !requested.start().isBefore(open.start()) && !requested.end().isAfter(open.end()));
        if (!inside) {
            return SlotCheck.OUTSIDE_OPERATING_HOURS;
        }
        if (maintenance.countOverlapping(resourceId, requested.start(), requested.end(), UUID.randomUUID()) > 0) {
            return SlotCheck.OVERLAPS_MAINTENANCE;
        }
        return SlotCheck.AVAILABLE;
    }

    /**
     * @param date the local calendar date in the resource's time zone; today (in that zone) when {@code null}
     */
    @PreAuthorize("@resourceAccess.isMemberOfOwner(#resourceId)")
    @Transactional(readOnly = true)
    public AvailabilityResponse availability(UUID resourceId, LocalDate date) {
        Resource resource = loader.requireVisible(resourceId);
        if (resource.getStatus() == ResourceStatus.INACTIVE) {
            throw new BusinessRuleException("This resource is inactive and has no availability.");
        }
        ZoneId zone = ZoneId.of(resource.getTimeZone());
        LocalDate day = date == null ? LocalDate.now(clock.withZone(zone)) : date;
        if (day.isBefore(EARLIEST_DATE) || day.isAfter(LATEST_DATE)) {
            throw new BadRequestException("The date must be between " + EARLIEST_DATE + " and " + LATEST_DATE + ".");
        }

        List<OperatingInterval> hours = schedules.findForDay(resourceId, (short) day.getDayOfWeek().getValue())
                .stream().map(entry -> new OperatingInterval(entry.getOpensAt(), entry.getClosesAt())).toList();
        List<TimeInterval> operating = AvailabilityCalculator.operatingIntervals(day, zone, hours);

        TimeInterval window = AvailabilityCalculator.dayWindow(day, zone);
        List<MaintenancePeriod> periods = maintenance.findActiveIntersecting(resourceId, window.start(), window.end());
        List<TimeInterval> blocked = periods.stream().map(MaintenancePeriod::interval).toList();
        List<TimeInterval> reserved = blockedSources.stream()
                .flatMap(source -> source.blockedIntervals(resourceId, window).stream()).toList();

        boolean resourceDown = resource.getStatus() == ResourceStatus.UNDER_MAINTENANCE;
        List<TimeInterval> afterMaintenance = AvailabilityCalculator.subtract(operating, blocked);
        List<TimeInterval> free = resourceDown ? List.of() : AvailabilityCalculator.subtract(afterMaintenance, reserved);

        UnavailableReason reason = null;
        if (free.isEmpty()) {
            reason = resourceDown ? UnavailableReason.RESOURCE_UNDER_MAINTENANCE
                    : operating.isEmpty() ? UnavailableReason.CLOSED
                    : afterMaintenance.isEmpty() ? UnavailableReason.MAINTENANCE_PERIOD : UnavailableReason.FULLY_BOOKED;
        }

        boolean showReasons = access.canManage(resourceId);
        List<MaintenanceNotice> notices = periods.stream().map(period -> new MaintenanceNotice(period.getStartsAt(),
                period.getEndsAt(), LocalDateTime.ofInstant(period.getStartsAt(), zone),
                LocalDateTime.ofInstant(period.getEndsAt(), zone), showReasons ? period.getReason() : null)).toList();

        return new AvailabilityResponse(resourceId, resource.getName(), resource.getStatus(), resource.getTimeZone(),
                day, day.getDayOfWeek(), operating.stream().map(i -> window(i, zone)).toList(), notices,
                reserved.stream().map(i -> window(i, zone)).toList(),
                free.stream().map(i -> window(i, zone)).toList(), reason);
    }

    private static Window window(TimeInterval interval, ZoneId zone) {
        return new Window(interval.start().atZone(zone).toLocalTime(), interval.end().atZone(zone).toLocalTime(),
                interval.start(), interval.end());
    }
}
