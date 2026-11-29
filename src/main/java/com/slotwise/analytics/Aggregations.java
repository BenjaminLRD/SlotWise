package com.slotwise.analytics;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

import com.slotwise.analytics.AnalyticsRepository.DailyRow;
import com.slotwise.analytics.AnalyticsRepository.MaintenanceStat;
import com.slotwise.analytics.AnalyticsRepository.MonthRow;
import com.slotwise.analytics.AnalyticsRepository.ReservationStat;
import com.slotwise.analytics.AnalyticsRepository.ResourceInfo;
import com.slotwise.analytics.AnalyticsRepository.SlotRow;
import com.slotwise.analytics.AnalyticsRepository.TrendRow;
import com.slotwise.analytics.AnalyticsRepository.WaitlistStat;
import com.slotwise.analytics.ReportingPeriods.DateRange;
import com.slotwise.analytics.dto.AnalyticsDtos.BucketCount;
import com.slotwise.analytics.dto.AnalyticsDtos.DailyUtilization;
import com.slotwise.analytics.dto.AnalyticsDtos.GroupRow;
import com.slotwise.analytics.dto.AnalyticsDtos.MaintenanceReport;
import com.slotwise.analytics.dto.AnalyticsDtos.MaintenanceRow;
import com.slotwise.analytics.dto.AnalyticsDtos.MonthPoint;
import com.slotwise.analytics.dto.AnalyticsDtos.PeriodInfo;
import com.slotwise.analytics.dto.AnalyticsDtos.ReservationSummary;
import com.slotwise.analytics.dto.AnalyticsDtos.TrendPoint;
import com.slotwise.analytics.dto.AnalyticsDtos.UtilizationReport;
import com.slotwise.analytics.dto.AnalyticsDtos.UtilizationRow;
import com.slotwise.analytics.dto.AnalyticsDtos.UtilizationSummary;
import com.slotwise.analytics.dto.AnalyticsDtos.WaitlistReport;
import com.slotwise.analytics.dto.AnalyticsDtos.WaitlistRow;

/**
 * Turns already aggregated database rows into report figures. Pure arithmetic: no database, no clock, so every
 * formula can be tested exactly. All percentages go through {@link Ratios#percent} (null for a zero denominator).
 */
final class Aggregations {

    static final int RANKING_SIZE = 5;
    static final String[] DAY_PARTS = { "Night (00-06)", "Morning (06-12)", "Afternoon (12-18)", "Evening (18-24)" };

    private Aggregations() {
    }

    // ---- reservations --------------------------------------------------------------------------------

    /** cancellation rate = cancelled / (confirmed + cancelled); bookings in the period, offers and unaccepted holds excluded. */
    static ReservationSummary reservationSummary(List<ReservationStat> stats, long upcoming) {
        long confirmed = stats.stream().mapToLong(ReservationStat::confirmed).sum();
        long cancelled = stats.stream().mapToLong(ReservationStat::cancelled).sum();
        double seconds = stats.stream().mapToDouble(ReservationStat::confirmedSeconds).sum();
        long bookings = confirmed + cancelled;
        return new ReservationSummary(confirmed, cancelled, upcoming, bookings, Ratios.percent(cancelled, bookings),
                Ratios.hours(seconds), Ratios.averageMinutes(seconds, confirmed));
    }

    static List<GroupRow> byResource(List<ReservationStat> stats) {
        return stats.stream().map(s -> new GroupRow(s.id(), s.name(), s.category(), s.confirmed(), s.cancelled(),
                Ratios.hours(s.confirmedSeconds()))).toList();
    }

    static List<GroupRow> byCategory(List<ReservationStat> stats) {
        Map<String, double[]> sums = new TreeMap<>();
        Map<String, String> labels = new HashMap<>();
        for (ReservationStat s : stats) {
            String key = s.category().strip().toLowerCase(Locale.ROOT);
            labels.putIfAbsent(key, s.category());
            double[] v = sums.computeIfAbsent(key, k -> new double[3]);
            v[0] += s.confirmed();
            v[1] += s.cancelled();
            v[2] += s.confirmedSeconds();
        }
        return sums.entrySet().stream().map(e -> new GroupRow(null, labels.get(e.getKey()), labels.get(e.getKey()),
                (long) e.getValue()[0], (long) e.getValue()[1], Ratios.hours(e.getValue()[2]))).toList();
    }

    /** One point per calendar day of the range (zeros included, so a chart has no gaps). */
    static List<TrendPoint> dailyTrend(List<TrendRow> rows, DateRange range) {
        Map<LocalDate, TrendRow> byDate = new HashMap<>();
        rows.forEach(r -> byDate.put(r.date(), r));
        List<TrendPoint> points = new ArrayList<>();
        for (LocalDate d = range.from(); !d.isAfter(range.to()); d = d.plusDays(1)) {
            TrendRow row = byDate.get(d);
            points.add(new TrendPoint(d.toString(), row == null ? 0 : row.confirmed(), row == null ? 0 : row.cancelled()));
        }
        return points;
    }

    static List<TrendPoint> monthlyTrend(List<TrendPoint> daily) {
        Map<String, long[]> months = new LinkedHashMap<>();
        for (TrendPoint p : daily) {
            long[] v = months.computeIfAbsent(p.bucket().substring(0, 7), k -> new long[2]);
            v[0] += p.confirmed();
            v[1] += p.cancelled();
        }
        return months.entrySet().stream().map(e -> new TrendPoint(e.getKey(), e.getValue()[0], e.getValue()[1])).toList();
    }

    static List<BucketCount> byDayOfWeek(List<SlotRow> slots) {
        long[] counts = new long[8];
        slots.forEach(s -> counts[s.dayOfWeek()] += s.count());
        List<BucketCount> out = new ArrayList<>();
        for (int d = 1; d <= 7; d++) {
            out.add(new BucketCount(d, DayOfWeek.of(d).getDisplayName(TextStyle.FULL, Locale.ENGLISH), counts[d]));
        }
        return out;
    }

    static List<BucketCount> byHour(List<SlotRow> slots) {
        long[] counts = new long[24];
        slots.forEach(s -> counts[s.hour()] += s.count());
        List<BucketCount> out = new ArrayList<>();
        for (int h = 0; h < 24; h++) {
            out.add(new BucketCount(h, String.format("%02d:00", h), counts[h]));
        }
        return out;
    }

    static List<BucketCount> byDayPart(List<BucketCount> hours) {
        long[] parts = new long[4];
        hours.forEach(h -> parts[h.key() / 6] += h.count());
        List<BucketCount> out = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            out.add(new BucketCount(i, DAY_PARTS[i], parts[i]));
        }
        return out;
    }

    /** The busiest buckets (count above zero), busiest first; ties keep their natural order. */
    static List<BucketCount> peaks(List<BucketCount> buckets, int limit) {
        return buckets.stream().filter(b -> b.count() > 0)
                .sorted(Comparator.comparingLong(BucketCount::count).reversed().thenComparingInt(BucketCount::key))
                .limit(limit).toList();
    }

    // ---- utilization ---------------------------------------------------------------------------------

    /**
     * utilization = reserved / usable * 100, where
     * usable = scheduled operating time - maintenance within it, and
     * reserved = confirmed reservation time within operating hours and outside maintenance.
     */
    static UtilizationReport utilization(PeriodInfo period, List<ResourceInfo> resources, List<DailyRow> rows,
            List<ReservationStat> reservationStats, DateRange range) {
        Map<UUID, double[]> perResource = new HashMap<>();
        Map<LocalDate, double[]> perDay = new TreeMap<>();
        for (DailyRow r : rows) {
            double usable = r.operatingSeconds() - r.maintenanceSeconds();
            double reserved = r.reservedSeconds() - r.reservedInMaintenanceSeconds();
            double[] v = perResource.computeIfAbsent(r.id(), k -> new double[3]);
            v[0] += r.operatingSeconds();
            v[1] += r.maintenanceSeconds();
            v[2] += reserved;
            double[] d = perDay.computeIfAbsent(r.date(), k -> new double[2]);
            d[0] += usable;
            d[1] += reserved;
        }

        List<UtilizationRow> byResource = new ArrayList<>();
        for (ResourceInfo info : resources) {
            double[] v = perResource.getOrDefault(info.id(), new double[3]);
            byResource.add(row(info.id(), info.name(), info.category(), info.timeZone(), v[0], v[1], v[2]));
        }

        Map<String, double[]> perCategory = new TreeMap<>();
        Map<String, String> labels = new HashMap<>();
        for (UtilizationRow r : byResource) {
            String key = r.category().strip().toLowerCase(Locale.ROOT);
            labels.putIfAbsent(key, r.category());
            double[] v = perCategory.computeIfAbsent(key, k -> new double[3]);
            v[0] += r.operatingHours();
            v[1] += r.maintenanceHours();
            v[2] += r.reservedHours();
        }
        // Category rows are built from the rounded hours of their resources: exact enough for display, and the
        // percentage is recomputed from the category totals, never averaged.
        List<UtilizationRow> byCategory = perCategory.entrySet().stream()
                .map(e -> hoursRow(null, labels.get(e.getKey()), labels.get(e.getKey()), "", e.getValue())).toList();

        List<DailyUtilization> daily = new ArrayList<>();
        for (LocalDate d = range.from(); !d.isAfter(range.to()); d = d.plusDays(1)) {
            double[] v = perDay.getOrDefault(d, new double[2]);
            daily.add(new DailyUtilization(d, Ratios.hours(v[0]), Ratios.hours(v[1]), Ratios.percent(v[1], v[0])));
        }

        double operating = byResource.stream().mapToDouble(UtilizationRow::operatingHours).sum();
        double maintenance = byResource.stream().mapToDouble(UtilizationRow::maintenanceHours).sum();
        double reserved = byResource.stream().mapToDouble(UtilizationRow::reservedHours).sum();
        double usable = operating - maintenance;
        long active = resources.stream().filter(r -> "ACTIVE".equals(r.status())).count();
        long withReservations = reservationStats.stream().filter(s -> s.confirmed() > 0).count();
        UtilizationSummary summary = new UtilizationSummary(active, withReservations, Ratios.round(operating, 2),
                Ratios.round(maintenance, 2), Ratios.round(usable, 2), Ratios.round(reserved, 2),
                Ratios.percent(reserved, usable));

        List<UtilizationRow> measurable = byResource.stream().filter(r -> r.utilizationPercent() != null).toList();
        List<UtilizationRow> most = measurable.stream().sorted(Comparator.comparing(UtilizationRow::utilizationPercent)
                .reversed().thenComparing(UtilizationRow::label)).limit(RANKING_SIZE).toList();
        List<UtilizationRow> least = measurable.stream().sorted(Comparator.comparing(UtilizationRow::utilizationPercent)
                .thenComparing(UtilizationRow::label)).limit(RANKING_SIZE).toList();

        List<String> notes = new ArrayList<>();
        notes.add("Utilization = confirmed reserved time / (scheduled operating time - maintenance) x 100.");
        notes.add("Resources with no scheduled operating time in the period have no utilization (shown as not available), not 0 %.");
        notes.add("Inactive resources are excluded; a resource-level 'under maintenance' status is a current flag, "
                + "not a period, so only maintenance periods reduce usable time.");
        return new UtilizationReport(period, summary, byResource, byCategory, daily, most, least, notes);
    }

    private static UtilizationRow row(UUID id, String name, String category, String zone, double operatingSecs,
            double maintenanceSecs, double reservedSecs) {
        double usable = operatingSecs - maintenanceSecs;
        return new UtilizationRow(id, name, category, zone, Ratios.hours(operatingSecs), Ratios.hours(maintenanceSecs),
                Ratios.hours(usable), Ratios.hours(reservedSecs), Ratios.percent(reservedSecs, usable));
    }

    /** Builds a row from totals that are already in hours. */
    private static UtilizationRow hoursRow(UUID id, String name, String category, String zone, double[] hours) {
        double usable = hours[0] - hours[1];
        return new UtilizationRow(id, name, category, zone, Ratios.round(hours[0], 2), Ratios.round(hours[1], 2),
                Ratios.round(usable, 2), Ratios.round(hours[2], 2), Ratios.percent(hours[2], usable));
    }

    // ---- waitlists -----------------------------------------------------------------------------------

    static WaitlistReport waitlist(PeriodInfo period, List<WaitlistStat> stats, long currentlyWaiting, boolean withRows) {
        long total = sum(stats, WaitlistStat::total);
        long offered = sum(stats, WaitlistStat::offered);
        long booked = sum(stats, WaitlistStat::booked);
        double toOffer = stats.stream().mapToDouble(WaitlistStat::joinToOfferSeconds).sum();
        double toAccept = stats.stream().mapToDouble(WaitlistStat::acceptSeconds).sum();
        List<WaitlistRow> rows = !withRows ? List.of() : stats.stream().map(s -> new WaitlistRow(s.id(), s.name(),
                s.total(), s.offered(), s.booked(), Ratios.percent(s.booked(), s.total()))).toList();
        return new WaitlistReport(period, total, currentlyWaiting, offered, booked, sum(stats, WaitlistStat::declined),
                sum(stats, WaitlistStat::offerExpired), sum(stats, WaitlistStat::ineligible),
                sum(stats, WaitlistStat::cancelledByUser), sum(stats, WaitlistStat::requestExpired),
                sum(stats, WaitlistStat::waiting), sum(stats, WaitlistStat::openOffers), Ratios.percent(booked, total),
                Ratios.percent(booked, offered), Ratios.averageSeconds(toOffer, offered),
                Ratios.averageSeconds(toAccept, booked), rows);
    }

    private static long sum(List<WaitlistStat> stats, java.util.function.ToLongFunction<WaitlistStat> f) {
        return stats.stream().mapToLong(f).sum();
    }

    // ---- maintenance ---------------------------------------------------------------------------------

    static MaintenanceReport maintenance(PeriodInfo period, List<MaintenanceStat> stats, List<MonthRow> months,
            UtilizationSummary utilization) {
        List<MaintenanceRow> byResource = stats.stream()
                .map(s -> new MaintenanceRow(s.id(), s.name(), s.category(), s.periods(), Ratios.hours(s.seconds()))).toList();
        Map<String, double[]> perCategory = new TreeMap<>();
        Map<String, String> labels = new HashMap<>();
        for (MaintenanceStat s : stats) {
            String key = s.category().strip().toLowerCase(Locale.ROOT);
            labels.putIfAbsent(key, s.category());
            double[] v = perCategory.computeIfAbsent(key, k -> new double[2]);
            v[0] += s.periods();
            v[1] += s.seconds();
        }
        List<MaintenanceRow> byCategory = perCategory.entrySet().stream().map(e -> new MaintenanceRow(null,
                labels.get(e.getKey()), labels.get(e.getKey()), (long) e.getValue()[0], Ratios.hours(e.getValue()[1]))).toList();
        List<MaintenanceRow> top = byResource.stream().filter(r -> r.hours() > 0)
                .sorted(Comparator.comparingDouble(MaintenanceRow::hours).reversed().thenComparing(MaintenanceRow::label))
                .limit(RANKING_SIZE).toList();
        long periods = stats.stream().mapToLong(MaintenanceStat::periods).sum();
        double totalHours = Ratios.hours(stats.stream().mapToDouble(MaintenanceStat::seconds).sum());
        List<MonthPoint> monthPoints = months.stream()
                .map(m -> new MonthPoint(m.month(), m.periods(), Ratios.hours(m.seconds()))).toList();
        return new MaintenanceReport(period, periods, totalHours, utilization.maintenanceHours(),
                Ratios.percent(utilization.maintenanceHours(), utilization.operatingHours()), byResource, byCategory,
                monthPoints, top);
    }
}
