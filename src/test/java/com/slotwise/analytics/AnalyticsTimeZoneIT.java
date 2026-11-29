package com.slotwise.analytics;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

import org.junit.jupiter.api.Test;

/**
 * Time zones and daylight saving, against PostgreSQL. A local operating day is converted to exact instants, so its
 * elapsed length changes on a DST day; each resource reads the requested dates on its own clock.
 */
class AnalyticsTimeZoneIT extends AnalyticsIntegrationTest {

    private UUID newYork(String name) {
        UUID id = resource(orgA, name, "Lab", "America/New_York", null, null);
        openDay(id, DayOfWeek.SUNDAY, "00:00", "06:00");
        return id;
    }

    @Test
    void theSpringForwardDayHasFiveElapsedOperatingHoursNotSix() throws Exception {
        UUID ny = newYork("NY"); // Sunday 2027-03-14: 00:00 EST to 06:00 EDT
        confirmed(ny, "2027-03-14T05:00:00Z", "2027-03-14T10:00:00Z"); // the whole opening window

        String json = orgReport("utilization", "period=CUSTOM&from=2027-03-14&to=2027-03-14");

        assertThat(num(json, "$.summary.operatingHours")).as("02:00-03:00 does not exist").isEqualTo(5.0);
        assertThat(num(json, "$.summary.reservedHours")).isEqualTo(5.0);
        assertThat(num(json, "$.summary.utilizationPercent")).isEqualTo(100.0);
    }

    @Test
    void theFallBackDayHasSevenElapsedOperatingHours() throws Exception {
        UUID ny = newYork("NY"); // Sunday 2027-11-07: 00:00 EDT to 06:00 EST
        confirmed(ny, "2027-11-07T04:00:00Z", "2027-11-07T05:00:00Z"); // 00:00-01:00 EDT

        String json = orgReport("utilization", "period=CUSTOM&from=2027-11-07&to=2027-11-07");

        assertThat(num(json, "$.summary.operatingHours")).as("01:00-02:00 happens twice").isEqualTo(7.0);
        assertThat(num(json, "$.summary.reservedHours")).isEqualTo(1.0);
        assertThat(num(json, "$.summary.utilizationPercent")).isEqualTo(14.29);
    }

    @Test
    void anOrdinarySundayHasSixHoursSoTheDifferenceIsReallyDst() throws Exception {
        newYork("NY");
        assertThat(num(orgReport("utilization", "period=CUSTOM&from=2027-03-21&to=2027-03-21"),
                "$.summary.operatingHours")).isEqualTo(6.0);
        // the same week spanning the change: 6 + 5 = 11 hours over the two Sundays
        assertThat(num(orgReport("utilization", "period=CUSTOM&from=2027-03-14&to=2027-03-21"),
                "$.summary.operatingHours")).isEqualTo(11.0);
    }

    @Test
    void aReservationAcrossTheSpringGapIsMeasuredInElapsedTime() throws Exception {
        UUID ny = newYork("NY");
        // 01:00 EST to 03:00 EDT local = one elapsed hour
        confirmed(ny, "2027-03-14T06:00:00Z", "2027-03-14T07:00:00Z");
        String json = orgReport("utilization", "period=CUSTOM&from=2027-03-14&to=2027-03-14");
        assertThat(num(json, "$.summary.reservedHours")).isEqualTo(1.0);
        assertThat(num(orgReport("reservations", "period=CUSTOM&from=2027-03-14&to=2027-03-14"),
                "$.summary.confirmedHours")).isEqualTo(1.0);
    }

    @Test
    void eachResourceReadsTheRequestedDatesOnItsOwnClock() throws Exception {
        UUID tokyo = resource(orgA, "Tokyo", "Lab", "Asia/Tokyo", "09:00", "18:00");     // UTC+9
        UUID ny = resource(orgA, "NY", "Lab", "America/New_York", "09:00", "18:00");      // UTC-5 until 10 March
        // Monday 2030-03-04 in Tokyo is [03-03T15:00Z, 03-04T15:00Z)
        confirmed(tokyo, "2030-03-04T00:00:00Z", "2030-03-04T01:00:00Z");   // 09:00 local: inside
        confirmed(tokyo, "2030-03-03T14:00:00Z", "2030-03-03T15:00:00Z");   // 23:00 on the 3rd local: outside
        confirmed(tokyo, "2030-03-04T16:00:00Z", "2030-03-04T17:00:00Z");   // 01:00 on the 5th local: outside
        // Monday 2030-03-04 in New York is [03-04T05:00Z, 03-05T05:00Z)
        confirmed(ny, "2030-03-04T14:00:00Z", "2030-03-04T15:00:00Z");      // 09:00 local: inside
        confirmed(ny, "2030-03-05T04:00:00Z", "2030-03-05T05:00:00Z");      // 23:00 local on the 4th: inside
        confirmed(ny, "2030-03-04T04:00:00Z", "2030-03-04T05:00:00Z");      // 23:00 on the 3rd local: outside

        String reservations = orgReport("reservations", "period=CUSTOM&from=2030-03-04&to=2030-03-04");
        assertThat(num(reservations, "$.byResource[?(@.label=='Tokyo')].confirmed")).isEqualTo(1);
        assertThat(num(reservations, "$.byResource[?(@.label=='NY')].confirmed")).isEqualTo(2);
        assertThat(num(reservations, "$.daily[0].confirmed")).as("all three are on the local 4th").isEqualTo(3);
        assertThat(num(reservations, "$.byHour[9].count")).as("hours are local: Tokyo 09 and New York 09").isEqualTo(2);
        assertThat(num(reservations, "$.byHour[23].count")).as("New York 23:00 local").isEqualTo(1);
        assertThat(num(reservations, "$.byDayOfWeek[0].count")).as("all three are local Mondays").isEqualTo(3);

        String utilization = orgReport("utilization", "period=CUSTOM&from=2030-03-04&to=2030-03-04");
        assertThat(num(utilization, "$.summary.operatingHours")).as("9 h in each zone").isEqualTo(18.0);
        assertThat(num(utilization, "$.byResource[?(@.label=='Tokyo')].reservedHours")).isEqualTo(1.0);
        assertThat(num(utilization, "$.byResource[?(@.label=='NY')].reservedHours"))
                .as("23:00 is outside opening hours, so only 09:00 counts").isEqualTo(1.0);
    }

    @Test
    void relativePeriodsUseTheReferenceZoneToDecideToday() throws Exception {
        String utc = orgReport("overview", "period=TODAY&zone=UTC");
        String tokyo = orgReport("overview", "period=TODAY&zone=Pacific/Kiritimati"); // UTC+14
        assertThat(value(utc, "$.period.from")).isEqualTo(LocalDate.now(ZoneId.of("UTC")).toString());
        assertThat(value(tokyo, "$.period.from")).isEqualTo(LocalDate.now(ZoneId.of("Pacific/Kiritimati")).toString());
        assertThat(value(tokyo, "$.period.referenceZone")).isEqualTo("Pacific/Kiritimati");
    }

    @Test
    void aResourceReportDefaultsToTheResourcesOwnZoneForToday() throws Exception {
        UUID kiritimati = resource(orgA, "Island", "Lab", "Pacific/Kiritimati", "09:00", "18:00");
        String json = body(admin, "/api/v1/resources/" + kiritimati + "/analytics/overview?period=TODAY");
        assertThat(value(json, "$.period.from")).isEqualTo(LocalDate.now(ZoneId.of("Pacific/Kiritimati")).toString());
        assertThat(value(json, "$.scope")).isEqualTo("RESOURCE");
    }
}
