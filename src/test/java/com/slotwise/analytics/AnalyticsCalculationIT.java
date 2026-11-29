package com.slotwise.analytics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.slotwise.resource.ResourceStatus;

/**
 * Every figure checked against a hand-computed dataset, on real PostgreSQL. The dataset (March 2030, UTC):
 *
 * <pre>
 * Lab  (category Lab,  open 08:00-18:00 daily = 70 h that week)
 *   R1 confirmed Mon 09-11 (2h)   R2 confirmed Mon 14-15:30 (1.5h)   R3 confirmed Tue 10-12 (2h)
 *   R4 cancelled Tue 15-16        R5 confirmed Thu 09-10 via accepted offer   R6 cancelled Thu 12-13 (was accepted)
 *   H1 OFFERED hold Wed 09-10 (not a reservation)   H2, H3 cancelled holds never accepted (not bookings)
 *   maintenance M1 Tue 11-13 (inside hours), M3 Sat 18-22 (outside hours), M2 cancelled (ignored)
 * Room (category Room, open 09:00-17:00 daily = 56 h that week)
 *   R7 confirmed Mon 09-17 (8h)   R8 confirmed Sun 07-10 (3h, starts before opening)
 * </pre>
 */
class AnalyticsCalculationIT extends AnalyticsIntegrationTest {

    private UUID lab;
    private UUID room;

    /** Builds the dataset above plus waitlist entries; returns nothing, ids are fields. */
    private void knownDataset() {
        lab = resource(orgA, "Lab", "Lab", "UTC", "08:00", "18:00");
        room = resource(orgA, "Room", "Room", "UTC", "09:00", "17:00");

        confirmed(lab, "2030-03-04T09:00:00Z", "2030-03-04T11:00:00Z");
        confirmed(lab, "2030-03-04T14:00:00Z", "2030-03-04T15:30:00Z");
        confirmed(lab, "2030-03-05T10:00:00Z", "2030-03-05T12:00:00Z");
        cancelled(lab, "2030-03-05T15:00:00Z", "2030-03-05T16:00:00Z");
        UUID r5 = reservation(orgA, lab, memberA, "2030-03-07T09:00:00Z", "2030-03-07T10:00:00Z", "CONFIRMED", "waitlist:" + UUID.randomUUID());
        UUID r6 = reservation(orgA, lab, memberA, "2030-03-07T12:00:00Z", "2030-03-07T13:00:00Z", "CANCELLED", "waitlist:" + UUID.randomUUID());
        UUID h1 = reservation(orgA, lab, memberA, "2030-03-06T09:00:00Z", "2030-03-06T10:00:00Z", "OFFERED", "waitlist:" + UUID.randomUUID());
        UUID h2 = reservation(orgA, lab, memberA, "2030-03-06T11:00:00Z", "2030-03-06T12:00:00Z", "CANCELLED", "waitlist:" + UUID.randomUUID());
        UUID h3 = reservation(orgA, lab, memberA, "2030-03-08T11:00:00Z", "2030-03-08T12:00:00Z", "CANCELLED", "waitlist:" + UUID.randomUUID());
        confirmed(room, "2030-03-04T09:00:00Z", "2030-03-04T17:00:00Z");
        confirmed(room, "2030-03-10T07:00:00Z", "2030-03-10T10:00:00Z");

        addMaintenance(lab, "2030-03-05T11:00:00Z", "2030-03-05T13:00:00Z", "Repairs");
        addMaintenance(lab, "2030-03-09T18:00:00Z", "2030-03-09T22:00:00Z", "After hours");
        UUID cancelledPeriod = addMaintenance(lab, "2030-03-08T08:00:00Z", "2030-03-08T18:00:00Z", "Cancelled");
        jdbc.update("update resource_maintenance set cancelled_at = now() where id = ?", cancelledPeriod);

        waitlistEntry(lab, "BOOKED", "2030-03-04T10:00:00Z", "2030-03-04T10:10:00Z", "2030-03-04T10:15:00Z", "ACCEPTED", r5, "2030-03-07T09:00:00Z");
        waitlistEntry(lab, "CANCELLED", "2030-03-04T11:00:00Z", "2030-03-04T11:30:00Z", "2030-03-04T11:40:00Z", "DECLINED", h2, "2030-03-06T11:00:00Z");
        waitlistEntry(lab, "EXPIRED", "2030-03-05T09:00:00Z", "2030-03-05T09:20:00Z", "2030-03-05T09:30:00Z", "OFFER_EXPIRED", h3, "2030-03-08T11:00:00Z");
        waitlistEntry(lab, "INELIGIBLE", "2030-03-06T09:00:00Z", null, "2030-03-06T09:05:00Z", "NO_LONGER_VALID", null, "2030-04-01T09:00:00Z");
        waitlistEntry(lab, "WAITING", "2030-03-06T10:00:00Z", null, null, null, null, "2030-04-02T09:00:00Z");
        waitlistEntry(lab, "CANCELLED", "2030-03-07T09:00:00Z", null, "2030-03-07T09:10:00Z", "CANCELLED_BY_USER", null, "2030-04-03T09:00:00Z");
        waitlistEntry(lab, "EXPIRED", "2030-03-08T09:00:00Z", null, "2030-03-08T09:30:00Z", "START_PASSED", null, "2030-04-04T09:00:00Z");
        waitlistEntry(lab, "BOOKED", "2030-03-09T09:00:00Z", "2030-03-09T09:01:00Z", "2030-03-09T09:02:00Z", "ACCEPTED", r6, "2030-03-07T12:00:00Z");
        waitlistEntry(lab, "WAITING", "2030-03-20T09:00:00Z", null, null, null, null, "2030-04-05T09:00:00Z"); // outside the cohort
        waitlistEntry(lab, "OFFERED", "2030-03-09T10:00:00Z", "2030-03-09T10:05:00Z", null, null, h1, "2030-03-06T09:00:00Z");
    }

    // ---- reservation metrics --------------------------------------------------------------------------

    @Test
    void reservationCountsHoursAndCancellationRateMatchTheDataset() throws Exception {
        knownDataset();
        String json = orgReport("reservations", MARCH_WEEK);

        assertThat(num(json, "$.summary.confirmed")).as("R1 R2 R3 R5 R7 R8").isEqualTo(6);
        assertThat(num(json, "$.summary.cancelled")).as("R4 and R6; never unaccepted holds").isEqualTo(2);
        assertThat(num(json, "$.summary.bookings")).isEqualTo(8);
        assertThat(num(json, "$.summary.cancellationRatePercent")).as("2 of 8").isEqualTo(25.0);
        assertThat(num(json, "$.summary.confirmedHours")).as("2+1.5+2+1+8+3").isEqualTo(17.5);
        assertThat(num(json, "$.summary.averageDurationMinutes")).isEqualTo(175.0);
        assertThat(num(json, "$.summary.upcoming")).isEqualTo(6);
    }

    @Test
    void offeredHoldsAndUnacceptedHoldsAreNeverCountedAsReservations() throws Exception {
        knownDataset();
        // H1 (OFFERED), H2 and H3 (cancelled, never accepted) exist in the table but contribute nothing.
        assertThat(rowCount("reservations")).isEqualTo(11);
        String json = orgReport("reservations", MARCH_WEEK);
        assertThat(num(json, "$.summary.confirmed") + num(json, "$.summary.cancelled")).isEqualTo(8);

        // Wednesday 03-06 holds only H1/H2: no booking that day
        List<Object> wed = com.jayway.jsonpath.JsonPath.read(json, "$.daily[?(@.bucket=='2030-03-06')].confirmed");
        assertThat(wed).containsExactly(0);
        assertThat(value(json, "$.byDayOfWeek[2].label")).isEqualTo("Wednesday");
        assertThat(num(json, "$.byDayOfWeek[2].count")).isZero();
    }

    @Test
    void anAcceptedOfferCountsAsAConfirmedReservationAndItsLaterCancellationAsACancelledBooking() throws Exception {
        knownDataset();
        String json = orgReport("reservations", "period=CUSTOM&from=2030-03-07&to=2030-03-07");
        assertThat(num(json, "$.summary.confirmed")).isEqualTo(1); // R5
        assertThat(num(json, "$.summary.cancelled")).isEqualTo(1); // R6
        assertThat(num(json, "$.summary.cancellationRatePercent")).isEqualTo(50.0);
    }

    @Test
    void groupingsByResourceCategoryWeekdayAndHourAreCorrect() throws Exception {
        knownDataset();
        String json = orgReport("reservations", MARCH_WEEK);

        assertThat(num(json, "$.byResource[?(@.label=='Lab')].confirmed")).isEqualTo(4);
        assertThat(num(json, "$.byResource[?(@.label=='Lab')].cancelled")).isEqualTo(2);
        assertThat(num(json, "$.byResource[?(@.label=='Room')].confirmedHours")).isEqualTo(11.0);
        assertThat(num(json, "$.byCategory[?(@.label=='Lab')].confirmedHours")).isEqualTo(6.5);
        assertThat(num(json, "$.byCategory[?(@.label=='Room')].confirmed")).isEqualTo(2);

        assertThat(num(json, "$.byDayOfWeek[0].count")).as("Monday: R1 R2 R7").isEqualTo(3);
        assertThat(num(json, "$.byDayOfWeek[1].count")).as("Tuesday: R3").isEqualTo(1);
        assertThat(num(json, "$.byDayOfWeek[3].count")).as("Thursday: R5").isEqualTo(1);
        assertThat(num(json, "$.byDayOfWeek[6].count")).as("Sunday: R8").isEqualTo(1);
        assertThat(num(json, "$.byHour[9].count")).as("R1 R5 R7 start at 09").isEqualTo(3);
        assertThat(num(json, "$.byHour[14].count")).isEqualTo(1);
        assertThat(num(json, "$.byHour[10].count")).isEqualTo(1);
        assertThat(num(json, "$.byHour[7].count")).isEqualTo(1);
        assertThat(num(json, "$.byDayPart[0].count")).as("night 00-06").isZero();
        assertThat(num(json, "$.byDayPart[1].count")).as("morning 06-12: 3+1+1").isEqualTo(5);
        assertThat(num(json, "$.byDayPart[2].count")).as("afternoon 12-18").isEqualTo(1);
        assertThat(num(json, "$.peakHours[0].key")).isEqualTo(9);
        assertThat(num(json, "$.peakDays[0].key")).as("Monday").isEqualTo(1);
    }

    @Test
    void theDailyAndMonthlyTrendsCoverEveryDay() throws Exception {
        knownDataset();
        String json = orgReport("reservations", MARCH_WEEK);

        assertThat((List<?>) value(json, "$.daily")).hasSize(7);
        assertThat(num(json, "$.daily[0].confirmed")).isEqualTo(3);   // 03-04: R1 R2 R7
        assertThat(num(json, "$.daily[1].confirmed")).isEqualTo(1);   // 03-05: R3
        assertThat(num(json, "$.daily[1].cancelled")).isEqualTo(1);   // R4
        assertThat(num(json, "$.daily[3].confirmed")).isEqualTo(1);   // 03-07: R5
        assertThat(num(json, "$.daily[3].cancelled")).isEqualTo(1);   // R6
        assertThat(num(json, "$.daily[6].confirmed")).isEqualTo(1);   // 03-10: R8
        assertThat((List<?>) value(json, "$.monthly")).hasSize(1);
        assertThat(num(json, "$.monthly[0].confirmed")).isEqualTo(6);
    }

    // ---- utilization ------------------------------------------------------------------------------------

    @Test
    void utilizationIsReservedOverOperatingMinusMaintenance() throws Exception {
        knownDataset();
        String json = orgReport("utilization", MARCH_WEEK);

        // Lab: operating 7 x 10 = 70; maintenance inside hours 2 (M1; M3 is after hours, M2 cancelled); usable 68;
        // reserved 2 + 1.5 + (R3 10-12 minus the hour inside M1 = 1) + 1 = 5.5 -> 8.09 %
        assertThat(num(json, "$.byResource[?(@.label=='Lab')].operatingHours")).isEqualTo(70.0);
        assertThat(num(json, "$.byResource[?(@.label=='Lab')].maintenanceHours")).isEqualTo(2.0);
        assertThat(num(json, "$.byResource[?(@.label=='Lab')].usableHours")).isEqualTo(68.0);
        assertThat(num(json, "$.byResource[?(@.label=='Lab')].reservedHours")).isEqualTo(5.5);
        assertThat(num(json, "$.byResource[?(@.label=='Lab')].utilizationPercent")).isEqualTo(8.09);
        // Room: operating 56; reserved 8 + 1 (R8 counts only 09-10, the part inside opening hours) = 9 -> 16.07 %
        assertThat(num(json, "$.byResource[?(@.label=='Room')].operatingHours")).isEqualTo(56.0);
        assertThat(num(json, "$.byResource[?(@.label=='Room')].reservedHours")).isEqualTo(9.0);
        assertThat(num(json, "$.byResource[?(@.label=='Room')].utilizationPercent")).isEqualTo(16.07);
        // Organization: 14.5 of 124 usable hours
        assertThat(num(json, "$.summary.operatingHours")).isEqualTo(126.0);
        assertThat(num(json, "$.summary.maintenanceHours")).isEqualTo(2.0);
        assertThat(num(json, "$.summary.usableHours")).isEqualTo(124.0);
        assertThat(num(json, "$.summary.reservedHours")).isEqualTo(14.5);
        assertThat(num(json, "$.summary.utilizationPercent")).isEqualTo(11.69);
        assertThat(num(json, "$.summary.activeResources")).isEqualTo(2);
        assertThat(num(json, "$.summary.resourcesWithReservations")).isEqualTo(2);
    }

    @Test
    void cancelledReservationsAndHoldsDoNotOccupyTime() throws Exception {
        knownDataset();
        // Wednesday (only H1, an OFFERED hold, and H2, a cancelled one): nothing reserved, full usable time.
        String json = orgReport("utilization", "period=CUSTOM&from=2030-03-06&to=2030-03-06");
        assertThat(num(json, "$.summary.reservedHours")).isZero();
        assertThat(num(json, "$.summary.utilizationPercent")).isEqualTo(0.0);
        assertThat(num(json, "$.summary.usableHours")).isEqualTo(18.0);
        // Tuesday has the cancelled R4 (15-16) which must not count either.
        String tuesday = orgReport("utilization", "period=CUSTOM&from=2030-03-05&to=2030-03-05");
        assertThat(num(tuesday, "$.byResource[?(@.label=='Lab')].reservedHours")).isEqualTo(1.0);
    }

    @Test
    void utilizationByCategoryAndDailyTrend() throws Exception {
        knownDataset();
        String json = orgReport("utilization", MARCH_WEEK);

        assertThat(num(json, "$.byCategory[?(@.label=='Lab')].utilizationPercent")).isEqualTo(8.09);
        assertThat(num(json, "$.byCategory[?(@.label=='Room')].utilizationPercent")).isEqualTo(16.07);
        assertThat((List<?>) value(json, "$.daily")).hasSize(7);
        assertThat(num(json, "$.daily[0].usableHours")).as("Mon: Lab 10 + Room 8").isEqualTo(18.0);
        assertThat(num(json, "$.daily[0].reservedHours")).as("2 + 1.5 + 8").isEqualTo(11.5);
        assertThat(num(json, "$.daily[0].utilizationPercent")).isEqualTo(63.89);
        assertThat(num(json, "$.daily[1].usableHours")).as("Tue: Lab 10-2 + Room 8").isEqualTo(16.0);
        assertThat(num(json, "$.daily[1].utilizationPercent")).as("1 of 16").isEqualTo(6.25);
        assertThat(value(json, "$.mostUsed[0].label")).isEqualTo("Room");
        assertThat(value(json, "$.leastUsed[0].label")).isEqualTo("Lab");
    }

    // ---- waitlist ---------------------------------------------------------------------------------------

    @Test
    void waitlistMetricsUseTheCohortOfEntriesCreatedInThePeriod() throws Exception {
        knownDataset();
        String json = orgReport("waitlists", MARCH_WEEK);

        assertThat(num(json, "$.totalEntries")).as("E1-E8 and E10; E9 was created later").isEqualTo(9);
        assertThat(num(json, "$.offersCreated")).as("E1 E2 E3 E8 E10").isEqualTo(5);
        assertThat(num(json, "$.accepted")).isEqualTo(2);
        assertThat(num(json, "$.declined")).isEqualTo(1);
        assertThat(num(json, "$.offerExpired")).isEqualTo(1);
        assertThat(num(json, "$.ineligible")).isEqualTo(1);
        assertThat(num(json, "$.cancelledByUser")).isEqualTo(1);
        assertThat(num(json, "$.requestExpired")).isEqualTo(1);
        assertThat(num(json, "$.stillWaiting")).as("E5 within the cohort").isEqualTo(1);
        assertThat(num(json, "$.openOffers")).isEqualTo(1);
        assertThat(num(json, "$.currentlyWaiting")).as("live: E5 and E9").isEqualTo(2);
        assertThat(num(json, "$.conversionRatePercent")).as("2 booked of 9 entries").isEqualTo(22.22);
        assertThat(num(json, "$.offerAcceptanceRatePercent")).as("2 booked of 5 offers").isEqualTo(40.0);
        assertThat(num(json, "$.averageSecondsToOffer")).isEqualTo(792);
        assertThat(num(json, "$.averageSecondsToAcceptance")).isEqualTo(180);
    }

    @Test
    void waitlistRatesAreNotAvailableWithoutEntries() throws Exception {
        resource(orgA, "Lab", "Lab", "UTC", "08:00", "18:00");
        getAs(admin, "/api/v1/organizations/" + orgA + "/analytics/waitlists?" + MARCH_WEEK).andExpect(status().isOk())
                .andExpect(jsonPath("$.totalEntries").value(0))
                .andExpect(jsonPath("$.conversionRatePercent").doesNotExist())
                .andExpect(jsonPath("$.offerAcceptanceRatePercent").doesNotExist())
                .andExpect(jsonPath("$.averageSecondsToOffer").doesNotExist());
    }

    // ---- maintenance ------------------------------------------------------------------------------------

    @Test
    void maintenanceTimeIsSeparateFromReservedTimeAndCancelledPeriodsAreIgnored() throws Exception {
        knownDataset();
        String json = orgReport("maintenance", MARCH_WEEK);

        assertThat(num(json, "$.periods")).as("M1 and M3; M2 is cancelled").isEqualTo(2);
        assertThat(num(json, "$.totalHours")).as("2 + 4 wall-clock hours").isEqualTo(6.0);
        assertThat(num(json, "$.hoursWithinOperatingTime")).as("only M1 cost operating time").isEqualTo(2.0);
        assertThat(num(json, "$.percentOfOperatingTimeLost")).isEqualTo(1.59);
        assertThat(num(json, "$.byResource[?(@.label=='Lab')].hours")).isEqualTo(6.0);
        assertThat(num(json, "$.byResource[?(@.label=='Room')].hours")).isZero();
        assertThat(value(json, "$.topResources[0].label")).isEqualTo("Lab");
        assertThat((List<?>) value(json, "$.topResources")).hasSize(1);
        assertThat(num(json, "$.byCategory[?(@.label=='Lab')].hours")).isEqualTo(6.0);
        assertThat(value(json, "$.byMonth[0].month")).isEqualTo("2030-03");
        assertThat(num(json, "$.byMonth[0].periods")).isEqualTo(2);
    }

    @Test
    void maintenanceIsClippedToThePeriod() throws Exception {
        UUID lab = resource(orgA, "Lab", "Lab", "UTC", "00:00", "23:59");
        addMaintenance(lab, "2030-03-04T22:00:00Z", "2030-03-05T02:00:00Z", "Overnight"); // 2h on the 4th, 2h on the 5th
        String json = orgReport("maintenance", "period=CUSTOM&from=2030-03-04&to=2030-03-04");
        assertThat(num(json, "$.totalHours")).isEqualTo(2.0);
        assertThat(num(json, "$.periods")).isEqualTo(1);
    }

    // ---- empty data, zero denominators ------------------------------------------------------------------

    @Test
    void anOrganizationWithoutAnyDataReportsZerosAndUnavailableRatios() throws Exception {
        String reservations = orgReport("reservations", MARCH_WEEK);
        assertThat(num(reservations, "$.summary.confirmed")).isZero();
        assertThat(value(reservations, "$.summary.cancellationRatePercent")).isNull();
        assertThat(value(reservations, "$.summary.averageDurationMinutes")).isNull();
        assertThat((List<?>) value(reservations, "$.byResource")).isEmpty();
        assertThat((List<?>) value(reservations, "$.peakHours")).isEmpty();
        assertThat((List<?>) value(reservations, "$.daily")).hasSize(7);

        String utilization = orgReport("utilization", MARCH_WEEK);
        assertThat(num(utilization, "$.summary.operatingHours")).isZero();
        assertThat(value(utilization, "$.summary.utilizationPercent")).isNull();
        String overview = orgReport("overview", MARCH_WEEK);
        assertThat(num(overview, "$.resources")).isZero();
    }

    @Test
    void aResourceWithoutAScheduleHasNoUtilizationButStillShowsItsReservations() throws Exception {
        UUID noSchedule = resource(orgA, "Unscheduled", "Lab", "UTC", null, null);
        confirmed(noSchedule, "2030-03-04T09:00:00Z", "2030-03-04T10:00:00Z");

        String utilization = orgReport("utilization", MARCH_WEEK);
        assertThat(value(utilization, "$.byResource[0].utilizationPercent")).isNull();
        assertThat(num(utilization, "$.byResource[0].operatingHours")).isZero();
        assertThat(num(orgReport("reservations", MARCH_WEEK), "$.summary.confirmed")).isEqualTo(1);
    }

    @Test
    void inactiveResourcesAreLeftOutOfUtilizationButTheirHistoryStaysInReservationCounts() throws Exception {
        UUID retired = resource(orgA, "Retired", "Lab", "UTC", "08:00", "18:00");
        confirmed(retired, "2030-03-04T09:00:00Z", "2030-03-04T10:00:00Z");
        setStatus(retired, ResourceStatus.INACTIVE);

        assertThat((List<?>) value(orgReport("utilization", MARCH_WEEK), "$.byResource")).isEmpty();
        assertThat(num(orgReport("reservations", MARCH_WEEK), "$.summary.confirmed")).isEqualTo(1);
    }

    // ---- date boundaries --------------------------------------------------------------------------------

    @Test
    void aReservationStartingExactlyAtMidnightBelongsToThatDayAndOneAtTheNextMidnightDoesNot() throws Exception {
        UUID lab = resource(orgA, "Lab", "Lab", "UTC", "00:00", "23:59");
        confirmed(lab, "2030-03-04T00:00:00Z", "2030-03-04T01:00:00Z");   // first instant of the 4th
        confirmed(lab, "2030-03-04T23:00:00Z", "2030-03-05T00:00:00Z");   // last hour of the 4th
        confirmed(lab, "2030-03-05T00:00:00Z", "2030-03-05T01:00:00Z");   // first instant of the 5th

        String fourth = orgReport("reservations", "period=CUSTOM&from=2030-03-04&to=2030-03-04");
        assertThat(num(fourth, "$.summary.confirmed")).isEqualTo(2);
        String fifth = orgReport("reservations", "period=CUSTOM&from=2030-03-05&to=2030-03-05");
        assertThat(num(fifth, "$.summary.confirmed")).isEqualTo(1);
        String both = orgReport("reservations", "period=CUSTOM&from=2030-03-04&to=2030-03-05");
        assertThat(num(both, "$.summary.confirmed")).as("no reservation is counted twice or lost").isEqualTo(3);
    }

    @Test
    void filtersNarrowTheReportToOneResourceOrCategory() throws Exception {
        knownDataset();
        String byCategory = orgReport("reservations", MARCH_WEEK + "&category=room");
        assertThat(num(byCategory, "$.summary.confirmed")).as("case-insensitive").isEqualTo(2);
        assertThat((List<?>) value(byCategory, "$.byResource")).hasSize(1);

        String byResource = orgReport("utilization", MARCH_WEEK + "&resourceId=" + lab);
        assertThat((List<?>) value(byResource, "$.byResource")).hasSize(1);
        assertThat(num(byResource, "$.summary.utilizationPercent")).isEqualTo(8.09);
    }

    // ---- analytics never writes -------------------------------------------------------------------------

    @Test
    void generatingEveryReportChangesNothingInTheDatabase() throws Exception {
        knownDataset();
        int reservations = rowCount("reservations");
        int entries = rowCount("waitlist_entries");
        int maintenance = rowCount("resource_maintenance");
        int resources = rowCount("resources");

        for (String kind : new String[] { "overview", "reservations", "utilization", "waitlists", "maintenance" }) {
            orgReport(kind, MARCH_WEEK);
        }
        getAs(admin, "/api/v1/organizations/" + orgA + "/analytics/reservations.csv?" + MARCH_WEEK).andExpect(status().isOk());

        assertThat(rowCount("reservations")).isEqualTo(reservations);
        assertThat(rowCount("waitlist_entries")).isEqualTo(entries);
        assertThat(rowCount("resource_maintenance")).isEqualTo(maintenance);
        assertThat(rowCount("resources")).isEqualTo(resources);
    }
}
