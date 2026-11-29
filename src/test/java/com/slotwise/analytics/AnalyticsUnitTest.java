package com.slotwise.analytics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.StringWriter;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.slotwise.analytics.AnalyticsRepository.DailyRow;
import com.slotwise.analytics.AnalyticsRepository.MaintenanceStat;
import com.slotwise.analytics.AnalyticsRepository.ReservationStat;
import com.slotwise.analytics.AnalyticsRepository.ResourceInfo;
import com.slotwise.analytics.AnalyticsRepository.SlotRow;
import com.slotwise.analytics.AnalyticsRepository.WaitlistStat;
import com.slotwise.analytics.ReportingPeriods.DateRange;
import com.slotwise.analytics.dto.AnalyticsDtos.BucketCount;
import com.slotwise.analytics.dto.AnalyticsDtos.PeriodInfo;
import com.slotwise.analytics.dto.AnalyticsDtos.UtilizationReport;
import com.slotwise.common.exception.BadRequestException;

/** Period resolution, number rules, CSV safety and the aggregation formulas, without a database. */
class AnalyticsUnitTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 6, 15); // a Monday

    // ---- periods ----------------------------------------------------------------------------------------

    @Test
    void relativePeriodsAreInclusiveCalendarDateRanges() {
        assertThat(ReportingPeriods.resolve(ReportPeriod.TODAY, null, null, TODAY)).isEqualTo(new DateRange(TODAY, TODAY));
        assertThat(ReportingPeriods.resolve(ReportPeriod.LAST_7_DAYS, null, null, TODAY))
                .isEqualTo(new DateRange(LocalDate.of(2026, 6, 9), TODAY));
        assertThat(ReportingPeriods.resolve(ReportPeriod.LAST_7_DAYS, null, null, TODAY).days()).isEqualTo(7);
        assertThat(ReportingPeriods.resolve(ReportPeriod.LAST_30_DAYS, null, null, TODAY).days()).isEqualTo(30);
        assertThat(ReportingPeriods.resolve(ReportPeriod.THIS_MONTH, null, null, TODAY))
                .isEqualTo(new DateRange(LocalDate.of(2026, 6, 1), TODAY));
        assertThat(ReportingPeriods.resolve(ReportPeriod.PREVIOUS_MONTH, null, null, TODAY))
                .isEqualTo(new DateRange(LocalDate.of(2026, 5, 1), LocalDate.of(2026, 5, 31)));
    }

    @Test
    void previousMonthHandlesYearEndAndLeapFebruary() {
        assertThat(ReportingPeriods.resolve(ReportPeriod.PREVIOUS_MONTH, null, null, LocalDate.of(2027, 1, 10)))
                .isEqualTo(new DateRange(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31)));
        assertThat(ReportingPeriods.resolve(ReportPeriod.PREVIOUS_MONTH, null, null, LocalDate.of(2028, 3, 1)))
                .isEqualTo(new DateRange(LocalDate.of(2028, 2, 1), LocalDate.of(2028, 2, 29)));
    }

    @Test
    void noPeriodMeansTheLastThirtyDaysOrCustomWhenDatesAreGiven() {
        assertThat(ReportingPeriods.resolve(null, null, null, TODAY).days()).isEqualTo(30);
        assertThat(ReportingPeriods.resolve(null, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 31), TODAY).days()).isEqualTo(31);
    }

    @Test
    void customRangesAreValidated() {
        LocalDate a = LocalDate.of(2026, 1, 1);
        assertThat(ReportingPeriods.resolve(ReportPeriod.CUSTOM, a, a, TODAY).days()).isEqualTo(1);
        assertThat(ReportingPeriods.resolve(ReportPeriod.CUSTOM, a, a.plusDays(365), TODAY).days())
                .as("366 days is the maximum").isEqualTo(366);
        assertThatThrownBy(() -> ReportingPeriods.resolve(ReportPeriod.CUSTOM, a, a.plusDays(366), TODAY))
                .isInstanceOf(BadRequestException.class).hasMessageContaining("at most 366 days");
        assertThatThrownBy(() -> ReportingPeriods.resolve(ReportPeriod.CUSTOM, a, a.minusDays(1), TODAY))
                .isInstanceOf(BadRequestException.class).hasMessageContaining("before its start");
        assertThatThrownBy(() -> ReportingPeriods.resolve(ReportPeriod.CUSTOM, a, null, TODAY))
                .isInstanceOf(BadRequestException.class).hasMessageContaining("both from and to");
        assertThatThrownBy(() -> ReportingPeriods.resolve(ReportPeriod.CUSTOM, LocalDate.of(1999, 1, 1), a, TODAY))
                .isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> ReportingPeriods.resolve(ReportPeriod.CUSTOM, a, LocalDate.of(2101, 1, 1), TODAY))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    void datesWithARelativePeriodAreRefusedRatherThanSilentlyIgnored() {
        assertThatThrownBy(() -> ReportingPeriods.resolve(ReportPeriod.LAST_7_DAYS, TODAY, TODAY, TODAY))
                .isInstanceOf(BadRequestException.class).hasMessageContaining("CUSTOM");
    }

    @Test
    void todayDependsOnTheReferenceZoneNotTheJvmDefault() {
        Clock clock = Clock.fixed(Instant.parse("2026-06-15T23:30:00Z"), ZoneOffset.UTC);
        assertThat(ReportingPeriods.today(clock, ZoneId.of("UTC"))).isEqualTo(LocalDate.of(2026, 6, 15));
        assertThat(ReportingPeriods.today(clock, ZoneId.of("Asia/Tokyo"))).isEqualTo(LocalDate.of(2026, 6, 16));
        assertThat(ReportingPeriods.today(clock, ZoneId.of("America/Los_Angeles"))).isEqualTo(LocalDate.of(2026, 6, 15));
    }

    @Test
    void zonesMustBeKnownIanaRegionIds() {
        assertThat(ReportingPeriods.zone(null)).isEqualTo(ZoneId.of("UTC"));
        assertThat(ReportingPeriods.zone("Europe/Berlin")).isEqualTo(ZoneId.of("Europe/Berlin"));
        assertThatThrownBy(() -> ReportingPeriods.zone("Mars/Base")).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> ReportingPeriods.zone("+05:00")).isInstanceOf(BadRequestException.class);
    }

    // ---- ratios ----------------------------------------------------------------------------------------

    @Test
    void zeroDenominatorsAreNotAvailableNeverZeroOrAnError() {
        assertThat(Ratios.percent(0, 0)).isNull();
        assertThat(Ratios.percent(5, 0)).isNull();
        assertThat(Ratios.percent(0, 10)).isEqualTo(0.0);
        assertThat(Ratios.averageMinutes(100, 0)).isNull();
        assertThat(Ratios.averageSeconds(100, 0)).isNull();
    }

    @Test
    void numbersAreRoundedHalfUp() {
        assertThat(Ratios.percent(1, 3)).isEqualTo(33.33);
        assertThat(Ratios.percent(2, 3)).isEqualTo(66.67);
        assertThat(Ratios.hours(5400)).isEqualTo(1.5);
        assertThat(Ratios.averageMinutes(3600 * 3, 6)).isEqualTo(30.0);
        assertThat(Ratios.averageSeconds(10, 4)).isEqualTo(3L);
    }

    // ---- CSV -------------------------------------------------------------------------------------------

    @Test
    void csvFieldsAreQuotedWhenNeededAndQuotesDoubled() {
        assertThat(CsvWriter.cell("plain")).isEqualTo("plain");
        assertThat(CsvWriter.cell("a,b")).isEqualTo("\"a,b\"");
        assertThat(CsvWriter.cell("say \"hi\"")).isEqualTo("\"say \"\"hi\"\"\"");
        assertThat(CsvWriter.cell("line1\nline2")).isEqualTo("\"line1\nline2\"");
        assertThat(CsvWriter.cell(null)).isEmpty();
    }

    @Test
    void csvTextBeginningWithAFormulaCharacterIsNeutralized() {
        assertThat(CsvWriter.cell("=1+1")).isEqualTo("'=1+1");
        assertThat(CsvWriter.cell("+SUM(A1)")).isEqualTo("'+SUM(A1)");
        assertThat(CsvWriter.cell("-2+3")).isEqualTo("'-2+3");
        assertThat(CsvWriter.cell("@cmd")).isEqualTo("'@cmd");
        assertThat(CsvWriter.cell("\t=1")).isEqualTo("'\t=1");
        assertThat(CsvWriter.cell("=HYPERLINK(\"http://x\",\"y\")")).isEqualTo("\"'=HYPERLINK(\"\"http://x\"\",\"\"y\"\")\"");
        assertThat(CsvWriter.cell("a=b")).isEqualTo("a=b");
    }

    @Test
    void csvNumbersAreNeverAltered() throws IOException {
        StringWriter out = new StringWriter();
        new CsvWriter(out).row("Lab", 12, 3.5, -4, null, "=x");
        assertThat(out.toString()).isEqualTo("Lab,12,3.5,-4,,'=x\r\n");
    }

    // ---- aggregation formulas --------------------------------------------------------------------------

    private static final UUID LAB = UUID.randomUUID();
    private static final UUID ROOM = UUID.randomUUID();
    private static final DateRange RANGE = new DateRange(LocalDate.of(2030, 3, 4), LocalDate.of(2030, 3, 5));
    private static final PeriodInfo PERIOD = new PeriodInfo(ReportPeriod.CUSTOM, RANGE.from(), RANGE.to(), 2, "UTC", "c");

    @Test
    void cancellationRateIsCancelledOverConfirmedPlusCancelled() {
        var summary = Aggregations.reservationSummary(List.of(
                new ReservationStat(LAB, "Lab", "Lab", 6, 2, 6 * 3600), new ReservationStat(ROOM, "Room", "Room", 0, 0, 0)), 4);

        assertThat(summary.confirmed()).isEqualTo(6);
        assertThat(summary.cancelled()).isEqualTo(2);
        assertThat(summary.bookings()).isEqualTo(8);
        assertThat(summary.cancellationRatePercent()).isEqualTo(25.0);
        assertThat(summary.confirmedHours()).isEqualTo(6.0);
        assertThat(summary.averageDurationMinutes()).isEqualTo(60.0);
        assertThat(summary.upcoming()).isEqualTo(4);
    }

    @Test
    void anEmptyDatasetHasZeroCountsAndUnavailableRatios() {
        var summary = Aggregations.reservationSummary(List.of(), 0);
        assertThat(summary.confirmed()).isZero();
        assertThat(summary.cancellationRatePercent()).isNull();
        assertThat(summary.averageDurationMinutes()).isNull();
        assertThat(summary.confirmedHours()).isZero();

        var waitlist = Aggregations.waitlist(PERIOD, List.of(), 0, true);
        assertThat(waitlist.totalEntries()).isZero();
        assertThat(waitlist.conversionRatePercent()).isNull();
        assertThat(waitlist.offerAcceptanceRatePercent()).isNull();
        assertThat(waitlist.averageSecondsToOffer()).isNull();
        assertThat(waitlist.averageSecondsToAcceptance()).isNull();
    }

    @Test
    void trendsFillEveryDayAndRollUpIntoMonths() {
        DateRange range = new DateRange(LocalDate.of(2030, 1, 30), LocalDate.of(2030, 2, 2));
        var daily = Aggregations.dailyTrend(List.of(new AnalyticsRepository.TrendRow(LocalDate.of(2030, 2, 1), 2, 1)), range);
        assertThat(daily).hasSize(4);
        assertThat(daily.get(0).confirmed()).isZero();
        assertThat(daily.get(2).bucket()).isEqualTo("2030-02-01");
        assertThat(daily.get(2).confirmed()).isEqualTo(2);
        var monthly = Aggregations.monthlyTrend(daily);
        assertThat(monthly).extracting(p -> p.bucket()).containsExactly("2030-01", "2030-02");
        assertThat(monthly.get(1).cancelled()).isEqualTo(1);
    }

    @Test
    void hoursAndWeekdaysAreBucketedAndPeaksOrdered() {
        List<SlotRow> slots = List.of(new SlotRow(1, 9, 3), new SlotRow(1, 14, 1), new SlotRow(2, 9, 2), new SlotRow(7, 23, 1));
        var hours = Aggregations.byHour(slots);
        assertThat(hours).hasSize(24);
        assertThat(hours.get(9).count()).isEqualTo(5);
        var days = Aggregations.byDayOfWeek(slots);
        assertThat(days.get(0).label()).isEqualTo("Monday");
        assertThat(days.get(0).count()).isEqualTo(4);
        var parts = Aggregations.byDayPart(hours);
        assertThat(parts).extracting(BucketCount::count).containsExactly(0L, 5L, 1L, 1L);
        assertThat(Aggregations.peaks(hours, 2)).extracting(BucketCount::key).containsExactly(9, 14);
        assertThat(Aggregations.peaks(Aggregations.byHour(List.of()), 3)).isEmpty();
    }

    @Test
    void utilizationIsReservedOverUsableAndMaintenanceReducesTheDenominator() {
        List<ResourceInfo> resources = List.of(new ResourceInfo(LAB, "Lab", "Lab", "UTC", "ACTIVE"));
        // one day: 10 h operating, 2 h maintenance, 3 h reserved of which 1 h lay inside the maintenance
        List<DailyRow> rows = List.of(new DailyRow(LAB, "Lab", "Lab", "UTC", RANGE.from(), 10 * 3600, 2 * 3600, 3 * 3600, 3600));

        UtilizationReport report = Aggregations.utilization(PERIOD, resources, rows, List.of(), RANGE);

        var lab = report.byResource().get(0);
        assertThat(lab.operatingHours()).isEqualTo(10.0);
        assertThat(lab.maintenanceHours()).isEqualTo(2.0);
        assertThat(lab.usableHours()).isEqualTo(8.0);
        assertThat(lab.reservedHours()).isEqualTo(2.0);
        assertThat(lab.utilizationPercent()).isEqualTo(25.0);
        assertThat(report.summary().utilizationPercent()).isEqualTo(25.0);
        assertThat(report.daily()).hasSize(2);
        assertThat(report.daily().get(0).utilizationPercent()).isEqualTo(25.0);
        assertThat(report.daily().get(1).utilizationPercent()).as("a day without operating time").isNull();
    }

    @Test
    void aResourceWithoutOperatingTimeHasNoUtilizationRatherThanZeroPercent() {
        List<ResourceInfo> resources = List.of(new ResourceInfo(LAB, "Lab", "Lab", "UTC", "ACTIVE"));
        UtilizationReport report = Aggregations.utilization(PERIOD, resources, List.of(), List.of(), RANGE);

        assertThat(report.byResource().get(0).utilizationPercent()).isNull();
        assertThat(report.summary().utilizationPercent()).isNull();
        assertThat(report.mostUsed()).isEmpty();
        assertThat(report.leastUsed()).isEmpty();
    }

    @Test
    void categoryUtilizationIsRecomputedFromTotalsNotAveraged() {
        UUID small = UUID.randomUUID();
        List<ResourceInfo> resources = List.of(new ResourceInfo(LAB, "Lab", "Lab", "UTC", "ACTIVE"),
                new ResourceInfo(small, "Lab 2", "lab", "UTC", "ACTIVE"));
        List<DailyRow> rows = List.of(
                new DailyRow(LAB, "Lab", "Lab", "UTC", RANGE.from(), 10 * 3600, 0, 10 * 3600, 0),   // 100 %
                new DailyRow(small, "Lab 2", "lab", "UTC", RANGE.from(), 2 * 3600, 0, 0, 0));          // 0 %

        UtilizationReport report = Aggregations.utilization(PERIOD, resources, rows, List.of(), RANGE);

        assertThat(report.byCategory()).hasSize(1); // "Lab" and "lab" are one category
        assertThat(report.byCategory().get(0).utilizationPercent()).as("10 of 12 hours, not (100 + 0) / 2").isEqualTo(83.33);
        assertThat(report.mostUsed().get(0).label()).isEqualTo("Lab");
        assertThat(report.leastUsed().get(0).label()).isEqualTo("Lab 2");
    }

    @Test
    void inactiveResourcesAreNotCountedAsActive() {
        List<ResourceInfo> resources = List.of(new ResourceInfo(LAB, "Lab", "Lab", "UTC", "ACTIVE"),
                new ResourceInfo(ROOM, "Room", "Room", "UTC", "UNDER_MAINTENANCE"));
        UtilizationReport report = Aggregations.utilization(PERIOD, resources, List.of(), List.of(), RANGE);
        assertThat(report.summary().activeResources()).isEqualTo(1);
    }

    @Test
    void waitlistRatesUseTheDocumentedDenominators() {
        var stat = new WaitlistStat(LAB, "Lab", 9, 5, 2, 1, 1, 1, 1, 1, 1, 1, 3960, 360);
        var report = Aggregations.waitlist(PERIOD, List.of(stat), 2, true);

        assertThat(report.conversionRatePercent()).as("booked / entries").isEqualTo(22.22);
        assertThat(report.offerAcceptanceRatePercent()).as("booked / offers").isEqualTo(40.0);
        assertThat(report.averageSecondsToOffer()).isEqualTo(792L);
        assertThat(report.averageSecondsToAcceptance()).isEqualTo(180L);
        assertThat(report.currentlyWaiting()).isEqualTo(2);
        assertThat(report.byResource()).hasSize(1);
    }

    @Test
    void maintenanceSeparatesWallClockHoursFromHoursInsideOperatingTime() {
        var stats = List.of(new MaintenanceStat(LAB, "Lab", "Lab", 2, 6 * 3600.0), new MaintenanceStat(ROOM, "Room", "Room", 0, 0));
        var utilization = new com.slotwise.analytics.dto.AnalyticsDtos.UtilizationSummary(2, 1, 126, 2, 124, 14.5, 11.69);

        var report = Aggregations.maintenance(PERIOD, stats, List.of(), utilization);

        assertThat(report.periods()).isEqualTo(2);
        assertThat(report.totalHours()).isEqualTo(6.0);
        assertThat(report.hoursWithinOperatingTime()).isEqualTo(2.0);
        assertThat(report.percentOfOperatingTimeLost()).isEqualTo(1.59);
        assertThat(report.topResources()).hasSize(1).first().extracting(r -> r.label()).isEqualTo("Lab");
    }
}
