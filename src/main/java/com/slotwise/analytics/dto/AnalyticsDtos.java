package com.slotwise.analytics.dto;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.slotwise.analytics.ReportPeriod;

/**
 * Response shapes of the analytics API. Everything is an aggregate over resources, categories, days and hours:
 * there is deliberately no user id, name, email or per-person figure anywhere. A {@code null} percentage or average
 * means "not available" (its denominator was zero), which is different from 0.
 */
public final class AnalyticsDtos {

    private AnalyticsDtos() {
    }

    /** The resolved reporting period. {@code convention} states how dates map to time (see docs/analytics.md). */
    public record PeriodInfo(ReportPeriod period, LocalDate from, LocalDate to, int days, String referenceZone,
            String convention) {
    }

    /**
     * @param confirmed               confirmed reservations starting in the period
     * @param cancelled               cancelled bookings starting in the period (never offer holds that were not accepted)
     * @param upcoming                confirmed reservations that have not ended yet, not limited to the period
     * @param bookings                confirmed + cancelled: the denominator of the cancellation rate
     * @param cancellationRatePercent cancelled / bookings * 100, null when there are no bookings
     * @param confirmedHours          full duration of the confirmed reservations starting in the period
     */
    public record ReservationSummary(long confirmed, long cancelled, long upcoming, long bookings,
            Double cancellationRatePercent, double confirmedHours, Double averageDurationMinutes) {
    }

    public record TrendPoint(String bucket, long confirmed, long cancelled) {
    }

    public record GroupRow(UUID id, String label, String category, long confirmed, long cancelled,
            double confirmedHours) {
    }

    public record BucketCount(int key, String label, long count) {
    }

    public record ReservationReport(PeriodInfo period, ReservationSummary summary, List<TrendPoint> daily,
            List<TrendPoint> monthly, List<GroupRow> byResource, List<GroupRow> byCategory,
            List<BucketCount> byDayOfWeek, List<BucketCount> byHour, List<BucketCount> byDayPart,
            List<BucketCount> peakHours, List<BucketCount> peakDays) {
    }

    /**
     * @param operatingHours    scheduled operating time in the period (exact elapsed hours, DST-aware)
     * @param maintenanceHours  the part of that operating time covered by maintenance periods
     * @param usableHours       operating minus maintenance: the denominator of utilization
     * @param reservedHours     confirmed reserved time inside the usable time: the numerator of utilization
     * @param utilizationPercent reserved / usable * 100, null when there is no usable time
     */
    public record UtilizationSummary(long activeResources, long resourcesWithReservations, double operatingHours,
            double maintenanceHours, double usableHours, double reservedHours, Double utilizationPercent) {
    }

    public record UtilizationRow(UUID id, String label, String category, String timeZone, double operatingHours,
            double maintenanceHours, double usableHours, double reservedHours, Double utilizationPercent) {
    }

    public record DailyUtilization(LocalDate date, double usableHours, double reservedHours,
            Double utilizationPercent) {
    }

    public record UtilizationReport(PeriodInfo period, UtilizationSummary summary, List<UtilizationRow> byResource,
            List<UtilizationRow> byCategory, List<DailyUtilization> daily, List<UtilizationRow> mostUsed,
            List<UtilizationRow> leastUsed, List<String> notes) {
    }

    public record WaitlistRow(UUID id, String label, long entries, long offers, long accepted,
            Double conversionRatePercent) {
    }

    /**
     * Cohort: waitlist entries <em>created</em> in the period. {@code currentlyWaiting} is a live count, not
     * limited to the period. Conversion = accepted / entries; offer acceptance = accepted / offers.
     */
    public record WaitlistReport(PeriodInfo period, long totalEntries, long currentlyWaiting, long offersCreated,
            long accepted, long declined, long offerExpired, long ineligible, long cancelledByUser,
            long requestExpired, long stillWaiting, long openOffers, Double conversionRatePercent,
            Double offerAcceptanceRatePercent, Long averageSecondsToOffer, Long averageSecondsToAcceptance,
            List<WaitlistRow> byResource) {
    }

    public record MaintenanceRow(UUID id, String label, String category, long periods, double hours) {
    }

    public record MonthPoint(String month, long periods, double hours) {
    }

    /**
     * {@code totalHours} is maintenance time inside the period on the wall clock (24 h days);
     * {@code hoursWithinOperatingTime} is only the part that fell inside scheduled operating hours, i.e. the time
     * that actually cost usable capacity.
     */
    public record MaintenanceReport(PeriodInfo period, long periods, double totalHours, double hoursWithinOperatingTime,
            Double percentOfOperatingTimeLost, List<MaintenanceRow> byResource, List<MaintenanceRow> byCategory,
            List<MonthPoint> byMonth, List<MaintenanceRow> topResources) {
    }

    /** The dashboard's summary: one call, bounded cost. */
    public record Overview(PeriodInfo period, String scope, long resources, ReservationSummary reservations,
            UtilizationSummary utilization, WaitlistReport waitlist, MaintenanceReport maintenance,
            List<TrendPoint> dailyTrend, List<UtilizationRow> mostUsed, List<UtilizationRow> leastUsed,
            List<BucketCount> peakHours) {
    }

    /** Everything a dashboard page shows, computed once. */
    public record Dashboard(Overview overview, ReservationReport reservations, UtilizationReport utilization) {
    }
}
