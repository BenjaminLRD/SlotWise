package com.slotwise.analytics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

/** CSV exports: format, escaping, formula protection, scoping, size and failure behaviour. */
class AnalyticsExportIT extends AnalyticsIntegrationTest {

    private String csv(String kind, String query) throws Exception {
        return body(admin, "/api/v1/organizations/" + orgA + "/analytics/" + kind + ".csv?" + query);
    }

    @Test
    void reservationsCsvHasAHeaderOneRowPerBookingAndLocalTimes() throws Exception {
        UUID tokyo = resource(orgA, "Tokyo", "Lab", "Asia/Tokyo", "09:00", "18:00");
        UUID id = confirmed(tokyo, "2030-03-04T00:00:00Z", "2030-03-04T01:30:00Z");
        cancelled(tokyo, "2030-03-04T05:00:00Z", "2030-03-04T06:00:00Z");
        reservation(orgA, tokyo, memberA, "2030-03-04T07:00:00Z", "2030-03-04T08:00:00Z", "OFFERED", "waitlist:" + UUID.randomUUID());

        List<String> lines = csv("reservations", MARCH_WEEK).lines().toList();

        assertThat(lines.get(0)).isEqualTo("reservation_id,resource,category,status,starts_local,ends_local,time_zone,duration_minutes");
        assertThat(lines).as("header + confirmed + cancelled; the OFFERED hold is not exported").hasSize(3);
        assertThat(lines.get(1)).isEqualTo(id + ",Tokyo,Lab,CONFIRMED,2030-03-04 09:00,2030-03-04 10:30,Asia/Tokyo,90");
        assertThat(lines.get(2)).contains("CANCELLED").contains("2030-03-04 14:00");
    }

    @Test
    void responseHeadersGiveASensibleFilenameAndAType() throws Exception {
        getAs(admin, "/api/v1/organizations/" + orgA + "/analytics/reservations.csv?" + MARCH_WEEK).andExpect(status().isOk())
                .andExpect(header().string("Content-Type", startsWith("text/csv")))
                .andExpect(header().string("Content-Disposition",
                        "attachment; filename=\"slotwise-reservations-org-a-2030-03-04_to_2030-03-10.csv\""))
                .andExpect(header().string("Cache-Control", containsString("no-store")));
        UUID lab = resource(orgA, "Lab", "Lab", "UTC", "08:00", "18:00");
        getAs(admin, "/api/v1/resources/" + lab + "/analytics/utilization.csv?" + MARCH_WEEK)
                .andExpect(header().string("Content-Disposition", startsWith("attachment; filename=\"slotwise-utilization-resource-")));
    }

    @Test
    void fieldsAreEscapedAndSpreadsheetFormulasAreNeutralized() throws Exception {
        UUID evil = resource(orgA, "x1", "@SUM(1)", "UTC", "08:00", "18:00");
        jdbc.update("update resources set name = ? where id = ?", "=HYPERLINK(\"http://evil.example\",\"click\")", evil);
        UUID comma = resource(orgA, "x2", "Lab", "UTC", "08:00", "18:00");
        jdbc.update("update resources set name = ? where id = ?", "Room, \"Big\"", comma);
        UUID plus = resource(orgA, "x3", "Lab", "UTC", "08:00", "18:00");
        jdbc.update("update resources set name = ? where id = ?", "+1-555-0100", plus);
        for (UUID r : new UUID[] { evil, comma, plus }) {
            confirmed(r, "2030-03-04T09:00:00Z", "2030-03-04T10:00:00Z");
        }

        String reservations = csv("reservations", MARCH_WEEK);
        String utilization = csv("utilization", MARCH_WEEK);

        for (String text : new String[] { reservations, utilization }) {
            assertThat(text).contains("\"'=HYPERLINK(\"\"http://evil.example\"\",\"\"click\"\")\"");
            assertThat(text).contains("\"Room, \"\"Big\"\"\"");
            assertThat(text).contains("'+1-555-0100");
            assertThat(text).contains("'@SUM(1)");
            // no cell of the export starts with a bare formula character
            for (String line : text.lines().skip(1).toList()) {
                assertThat(line).doesNotContain(",=").doesNotContain(",@").doesNotContain(",+1-555");
            }
        }
    }

    @Test
    void utilizationCsvListsOneRowPerResourceAndOperatingDayWithBlankPercentWhenNothingIsUsable() throws Exception {
        UUID lab = resource(orgA, "Lab", "Lab", "UTC", null, null);
        openDay(lab, java.time.DayOfWeek.MONDAY, "09:00", "10:00");
        openDay(lab, java.time.DayOfWeek.TUESDAY, "09:00", "11:00");
        confirmed(lab, "2030-03-05T09:00:00Z", "2030-03-05T10:00:00Z");
        addMaintenance(lab, "2030-03-04T09:00:00Z", "2030-03-04T10:00:00Z", "Whole Monday window");

        List<String> lines = csv("utilization", MARCH_WEEK).lines().toList();

        assertThat(lines.get(0)).isEqualTo("resource,category,time_zone,date,operating_hours,maintenance_hours,usable_hours,reserved_hours,utilization_percent");
        assertThat(lines).hasSize(3);
        assertThat(lines.get(1)).isEqualTo("Lab,Lab,UTC,2030-03-04,1.0,1.0,0.0,0.0,"); // nothing usable: no percentage
        assertThat(lines.get(2)).isEqualTo("Lab,Lab,UTC,2030-03-05,2.0,0.0,2.0,1.0,50.0");
    }

    @Test
    void anEmptyScopeProducesJustTheHeader() throws Exception {
        assertThat(csv("reservations", MARCH_WEEK).lines().count()).isEqualTo(1);
        assertThat(csv("utilization", MARCH_WEEK).lines().count()).isEqualTo(1);
    }

    @Test
    void aLargeExportIsStreamedCompleteAndInOrder() throws Exception {
        UUID lab = resource(orgA, "Lab", "Lab", "UTC", "00:00", "23:59");
        jdbc.update("""
                insert into reservations (organization_id, resource_id, user_id, starts_at, ends_at, status,
                                          idempotency_key, request_fingerprint)
                select ?, ?, ?, timestamptz '2030-02-01 00:00+00' + g * interval '1 hour',
                       timestamptz '2030-02-01 00:00+00' + g * interval '1 hour' + interval '30 minutes',
                       'CONFIRMED', gen_random_uuid()::text, 'x'
                from generate_series(0, 4999) g
                """, orgA, lab, memberA);

        String text = csv("reservations", "period=CUSTOM&from=2030-01-01&to=2030-12-31");
        List<String> lines = text.lines().toList();

        assertThat(lines).hasSize(5001);
        assertThat(lines.get(1)).contains("2030-02-01 00:00");
        assertThat(lines.get(5000)).contains("2030-08-28 07:00"); // 4999 hours after the first one
    }

    @Test
    void aRefusedOrInvalidExportIsAProblemDocumentNotAFile() throws Exception {
        getAs(admin, "/api/v1/organizations/" + orgA + "/analytics/reservations.csv?period=CUSTOM&from=2030-01-01&to=2031-12-31")
                .andExpect(status().isBadRequest()).andExpect(header().doesNotExist("Content-Disposition"))
                .andExpect(content().string(containsString("at most 366 days")));
        getAs(login("member-a@an.test"), "/api/v1/organizations/" + orgA + "/analytics/reservations.csv?" + MARCH_WEEK)
                .andExpect(status().isForbidden()).andExpect(header().doesNotExist("Content-Disposition"));
    }

    @Test
    void theExportFollowsTheSameFiltersAsTheReport() throws Exception {
        UUID lab = resource(orgA, "Lab", "Lab", "UTC", "08:00", "18:00");
        UUID room = resource(orgA, "Room", "Room", "UTC", "08:00", "18:00");
        confirmed(lab, "2030-03-04T09:00:00Z", "2030-03-04T10:00:00Z");
        confirmed(room, "2030-03-04T09:00:00Z", "2030-03-04T10:00:00Z");

        assertThat(csv("reservations", MARCH_WEEK + "&category=Room").lines().count()).isEqualTo(2);
        assertThat(csv("reservations", MARCH_WEEK + "&resourceId=" + lab).lines().count()).isEqualTo(2);
        assertThat(csv("reservations", "period=CUSTOM&from=2030-03-05&to=2030-03-05").lines().count()).isEqualTo(1);
    }
}
