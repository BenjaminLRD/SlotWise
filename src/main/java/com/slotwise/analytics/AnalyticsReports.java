package com.slotwise.analytics;

import java.time.Clock;
import java.time.ZoneId;
import java.util.List;

import org.springframework.stereotype.Component;

import com.slotwise.analytics.AnalyticsRepository.MaintenanceStat;
import com.slotwise.analytics.AnalyticsRepository.ReservationStat;
import com.slotwise.analytics.AnalyticsRepository.ResourceInfo;
import com.slotwise.analytics.AnalyticsRepository.Scope;
import com.slotwise.analytics.ReportingPeriods.DateRange;
import com.slotwise.analytics.dto.AnalyticsDtos.BucketCount;
import com.slotwise.analytics.dto.AnalyticsDtos.Dashboard;
import com.slotwise.analytics.dto.AnalyticsDtos.MaintenanceReport;
import com.slotwise.analytics.dto.AnalyticsDtos.Overview;
import com.slotwise.analytics.dto.AnalyticsDtos.PeriodInfo;
import com.slotwise.analytics.dto.AnalyticsDtos.ReservationReport;
import com.slotwise.analytics.dto.AnalyticsDtos.TrendPoint;
import com.slotwise.analytics.dto.AnalyticsDtos.UtilizationReport;
import com.slotwise.analytics.dto.AnalyticsDtos.WaitlistReport;
import com.slotwise.common.exception.BadRequestException;

/**
 * Builds reports for an <em>already authorized</em> scope. It has no security annotations on purpose: the secured
 * entry points are in {@link AnalyticsService}, which decides the scope; this class only runs read-only queries.
 */
@Component
class AnalyticsReports {

    static final String CONVENTION = "Dates are calendar dates interpreted in each resource's own IANA time zone "
            + "([from 00:00, to+1 00:00) per resource, as exact instants). Relative periods use the reference zone to decide 'today'.";
    static final int MAX_CATEGORY_LENGTH = 50;

    /** A validated request: the date range, the reference zone, the scope and the period description. */
    record Resolved(DateRange range, PeriodInfo info, Scope scope) {
    }

    private final AnalyticsRepository repository;
    private final Clock clock;

    AnalyticsReports(AnalyticsRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    /**
     * @param base        organization plus (optionally) the manager's resource ids or the single resource
     * @param defaultZone reference zone when the query names none
     */
    Resolved resolve(AnalyticsQuery query, Scope base, ZoneId defaultZone) {
        ZoneId zone = query.zone() == null || query.zone().isBlank() ? defaultZone : ReportingPeriods.zone(query.zone());
        DateRange range = ReportingPeriods.resolve(query.period(), query.from(), query.to(),
                ReportingPeriods.today(clock, zone));
        String category = query.category() == null || query.category().isBlank() ? null : query.category().strip();
        if (category != null && category.length() > MAX_CATEGORY_LENGTH) {
            throw new BadRequestException("The category filter is too long.");
        }
        ReportPeriod effective = query.period() != null ? query.period()
                : query.from() != null || query.to() != null ? ReportPeriod.CUSTOM : ReportPeriod.LAST_30_DAYS;
        PeriodInfo info = new PeriodInfo(effective, range.from(), range.to(), range.days(), zone.getId(), CONVENTION);
        return new Resolved(range, info, new Scope(base.organizationId(), base.resourceIds(), base.resourceId(), category));
    }

    ReservationReport reservations(Resolved r) {
        List<ReservationStat> stats = repository.reservationStats(r.scope(), r.range());
        List<TrendPoint> daily = Aggregations.dailyTrend(repository.trend(r.scope(), r.range()), r.range());
        var slots = repository.slots(r.scope(), r.range());
        List<BucketCount> hours = Aggregations.byHour(slots);
        List<BucketCount> days = Aggregations.byDayOfWeek(slots);
        return new ReservationReport(r.info(),
                Aggregations.reservationSummary(stats, repository.upcoming(r.scope(), r.range(), clock.instant())),
                daily, Aggregations.monthlyTrend(daily), Aggregations.byResource(stats), Aggregations.byCategory(stats),
                days, hours, Aggregations.byDayPart(hours), Aggregations.peaks(hours, 3), Aggregations.peaks(days, 3));
    }

    UtilizationReport utilization(Resolved r) {
        List<ResourceInfo> resources = repository.resources(r.scope(), r.range(), false);
        return Aggregations.utilization(r.info(), resources, repository.daily(r.scope(), r.range()),
                repository.reservationStats(r.scope(), r.range()), r.range());
    }

    WaitlistReport waitlists(Resolved r) {
        return Aggregations.waitlist(r.info(), repository.waitlistStats(r.scope(), r.range()),
                repository.currentlyWaiting(r.scope(), r.range()), true);
    }

    MaintenanceReport maintenance(Resolved r) {
        UtilizationReport utilization = utilization(r);
        return maintenance(r, utilization);
    }

    private MaintenanceReport maintenance(Resolved r, UtilizationReport utilization) {
        List<MaintenanceStat> stats = repository.maintenanceStats(r.scope(), r.range());
        return Aggregations.maintenance(r.info(), stats, repository.maintenanceMonths(r.scope(), r.range()),
                utilization.summary());
    }

    /** The dashboard summary; each underlying query runs once. */
    Overview overview(Resolved r, String scopeLabel) {
        return dashboard(r, scopeLabel).overview();
    }

    Dashboard dashboard(Resolved r, String scopeLabel) {
        ReservationReport reservations = reservations(r);
        UtilizationReport utilization = utilization(r);
        WaitlistReport waitlist = waitlists(r);
        MaintenanceReport maintenance = maintenance(r, utilization);
        Overview overview = new Overview(r.info(), scopeLabel, utilization.byResource().size(), reservations.summary(),
                utilization.summary(), waitlist, maintenance, reservations.daily(), utilization.mostUsed(),
                utilization.leastUsed(), reservations.peakHours());
        return new Dashboard(overview, reservations, utilization);
    }
}
