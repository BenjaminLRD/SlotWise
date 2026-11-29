package com.slotwise.resource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;

import com.jayway.jsonpath.JsonPath;
import com.slotwise.organization.MembershipStatus;
import com.slotwise.organization.Role;
import com.slotwise.reservation.ReservationIntegrationTest;

/**
 * The date-range calendar endpoint against PostgreSQL: it must agree with the single-date availability, treat time zones
 * and daylight saving exactly, respect authorization and privacy, and reject bad input.
 */
class ResourceCalendarIT extends ReservationIntegrationTest {

    private UUID orgId;
    private UUID lab;
    private UUID adminId;
    private UUID memberId;
    private UUID managerId;
    private MockHttpSession admin;
    private MockHttpSession member;
    private MockHttpSession manager;

    @BeforeEach
    void world() throws Exception {
        adminId = registerUser("admin@cal.test");
        orgId = createOrganization(adminId, "cal-org");
        memberId = registerUser("member@cal.test");
        addMember(orgId, memberId, Role.USER);
        managerId = registerUser("manager@cal.test");
        addMember(orgId, managerId, Role.RESOURCE_MANAGER);
        lab = createResource(orgId, "Lab");
        assign(orgId, lab, managerId);
        admin = login("admin@cal.test");
        member = login("member@cal.test");
        manager = login("manager@cal.test");
    }

    private String calendar(MockHttpSession session, UUID resource, String query) throws Exception {
        return getAs(session, "/api/v1/resources/" + resource + "/calendar" + query).andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString();
    }

    private static List<Object> list(String json, String path) {
        return JsonPath.read(json, path);
    }

    // ---- shape and agreement with the existing availability ------------------------------------------------

    @Test
    void aWeekIsOneCallWithOneEntryPerLocalDate() throws Exception {
        for (DayOfWeek day : DayOfWeek.values()) {
            if (day != DayOfWeek.WEDNESDAY) {
                openDay(lab, day, "09:00", "17:00");
            }
        }
        String json = calendar(member, lab, "?from=2030-03-04");

        assertThat(list(json, "$.days")).hasSize(7);
        assertThat(JsonPath.<String>read(json, "$.from")).isEqualTo("2030-03-04");
        assertThat(JsonPath.<String>read(json, "$.to")).isEqualTo("2030-03-10");
        assertThat(JsonPath.<String>read(json, "$.timeZone")).isEqualTo("UTC");
        assertThat(JsonPath.<String>read(json, "$.days[0].dayOfWeek")).isEqualTo("MONDAY");
        assertThat(JsonPath.<Boolean>read(json, "$.days[2].closed")).as("Wednesday has no hours").isTrue();
        assertThat(list(json, "$.days[2].available")).isEmpty();
        assertThat(JsonPath.<Integer>read(json, "$.days[0].available[0].startMinute")).isEqualTo(540);
        assertThat(JsonPath.<Integer>read(json, "$.days[0].available[0].endMinute")).isEqualTo(1020);
        assertThat(JsonPath.<String>read(json, "$.serverNow")).isNotBlank();
    }

    @Test
    void theCalendarAgreesWithTheSingleDateAvailabilityOnEveryDay() throws Exception {
        openDay(lab, DayOfWeek.MONDAY, "08:00", "12:00");
        openDay(lab, DayOfWeek.MONDAY, "13:00", "18:00");
        openDay(lab, DayOfWeek.TUESDAY, "09:00", "17:00");
        addMaintenance(lab, "2030-03-04T10:00:00Z", "2030-03-04T11:00:00Z", "Repairs");
        addMaintenance(lab, "2030-03-05T16:00:00Z", "2030-03-06T02:00:00Z", "Overnight");
        insertConfirmed(orgId, lab, memberId, java.time.Instant.parse("2030-03-04T14:00:00Z"), java.time.Instant.parse("2030-03-04T15:30:00Z"));
        insertConfirmed(orgId, lab, adminId, java.time.Instant.parse("2030-03-05T09:00:00Z"), java.time.Instant.parse("2030-03-05T10:00:00Z"));

        String week = calendar(member, lab, "?from=2030-03-04&days=7");
        for (int i = 0; i < 7; i++) {
            LocalDate date = LocalDate.of(2030, 3, 4).plusDays(i);
            String single = getAs(member, "/api/v1/resources/" + lab + "/availability?date=" + date).andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            List<Object> expected = list(single, "$.available[*].startInstant");
            List<Object> expectedEnds = list(single, "$.available[*].endInstant");
            List<Object> actual = list(week, "$.days[" + i + "].available[*].startsAt");
            List<Object> actualEnds = list(week, "$.days[" + i + "].available[*].endsAt");
            assertThat(actual).as("starts of " + date).isEqualTo(expected);
            assertThat(actualEnds).as("ends of " + date).isEqualTo(expectedEnds);
        }
    }

    @Test
    void reservationsHoldsAndMaintenanceAreRepresentedPerDay() throws Exception {
        openAllWeek(lab, "08:00", "18:00");
        addMaintenance(lab, "2030-03-05T09:00:00Z", "2030-03-05T10:00:00Z", "Repairs");
        insertConfirmed(orgId, lab, memberId, java.time.Instant.parse("2030-03-05T12:00:00Z"), java.time.Instant.parse("2030-03-05T13:30:00Z"));
        // an offer hold blocks time exactly like a booking and is shown as occupied
        jdbc.update("""
                insert into reservations (organization_id, resource_id, user_id, starts_at, ends_at, status, offer_expires_at,
                                          idempotency_key, request_fingerprint)
                values (?, ?, ?, '2030-03-05 15:00+00', '2030-03-05 16:00+00', 'OFFERED', now() + interval '1 day', ?, 'x')
                """, orgId, lab, adminId, "waitlist:" + UUID.randomUUID());
        // a cancelled reservation frees its time
        jdbc.update("""
                insert into reservations (organization_id, resource_id, user_id, starts_at, ends_at, status, cancelled_at,
                                          idempotency_key, request_fingerprint)
                values (?, ?, ?, '2030-03-05 17:00+00', '2030-03-05 18:00+00', 'CANCELLED', now(), ?, 'x')
                """, orgId, lab, adminId, UUID.randomUUID().toString());

        String json = calendar(member, lab, "?from=2030-03-05&days=1");

        assertThat(list(json, "$.days[0].maintenance")).hasSize(1);
        assertThat(list(json, "$.days[0].reserved[*].startMinute")).containsExactly(720, 900);
        assertThat(list(json, "$.days[0].available[*].startMinute")).containsExactly(480, 600, 810, 960);
        assertThat(list(json, "$.days[0].available[*].endMinute")).containsExactly(540, 720, 900, 1080);
    }

    @Test
    void maintenanceCrossingMidnightAppearsOnBothDays() throws Exception {
        openAllWeek(lab, "00:00", "23:59");
        addMaintenance(lab, "2030-03-05T22:00:00Z", "2030-03-06T06:00:00Z", "Overnight");
        String json = calendar(manager, lab, "?from=2030-03-05&days=2");
        assertThat(JsonPath.<Integer>read(json, "$.days[0].maintenance[0].startMinute")).isEqualTo(1320);
        assertThat(JsonPath.<Integer>read(json, "$.days[0].maintenance[0].endMinute")).isEqualTo(1440);
        assertThat(JsonPath.<Integer>read(json, "$.days[1].maintenance[0].startMinute")).isZero();
        assertThat(JsonPath.<Integer>read(json, "$.days[1].maintenance[0].endMinute")).isEqualTo(360);
    }

    @Test
    void aWeekWithNoOperatingHoursIsAllClosed() throws Exception {
        String json = calendar(member, lab, "?from=2030-03-04");
        assertThat(list(json, "$.days[?(@.closed == true)]")).hasSize(7);
        assertThat(list(json, "$.days[*].available[*]")).isEmpty();
    }

    @Test
    void weeksCrossingMonthAndYearBoundariesAreContinuous() throws Exception {
        openAllWeek(lab, "09:00", "10:00");
        String json = calendar(member, lab, "?from=2030-12-29");
        assertThat(list(json, "$.days[*].date")).containsExactly("2030-12-29", "2030-12-30", "2030-12-31", "2031-01-01",
                "2031-01-02", "2031-01-03", "2031-01-04");
    }

    // ---- privacy ---------------------------------------------------------------------------------------------

    @Test
    void reservationsAreBareIntervalsWithNoPersonalOrReservationData() throws Exception {
        openAllWeek(lab, "08:00", "18:00");
        UUID reservation = bookOk(member, lab, at(5, "10:00"), at(5, "11:00"));

        String json = calendar(login("admin@cal.test"), lab, "?from=" + day(5) + "&days=1");
        String asMember = calendar(login("member@cal.test"), lab, "?from=" + day(5) + "&days=1");

        for (String body : new String[] { json, asMember }) {
            assertThat(list(body, "$.days[0].reserved")).hasSize(1);
            assertThat(JsonPath.<java.util.Map<String, Object>>read(body, "$.days[0].reserved[0]").keySet())
                    .containsExactlyInAnyOrder("startsAt", "endsAt", "startMinute", "endMinute", "startOffset", "endOffset");
            assertThat(body).doesNotContain(reservation.toString()).doesNotContain(memberId.toString())
                    .doesNotContain("member@cal.test").doesNotContain("userId").doesNotContain("userName");
        }
    }

    @Test
    void maintenanceReasonsAreOnlyForPeopleWhoManageTheResource() throws Exception {
        openAllWeek(lab, "08:00", "18:00");
        addMaintenance(lab, "2030-03-05T09:00:00Z", "2030-03-05T10:00:00Z", "Replace the projector");

        assertThat(calendar(member, lab, "?from=2030-03-05&days=1")).doesNotContain("projector");
        assertThat(calendar(manager, lab, "?from=2030-03-05&days=1")).contains("Replace the projector");
        assertThat(calendar(admin, lab, "?from=2030-03-05&days=1")).contains("Replace the projector");
    }

    // ---- time zones and daylight saving --------------------------------------------------------------------

    @Test
    void daysFollowTheResourcesZoneNotTheServers() throws Exception {
        UUID tokyo = createResource(orgId, "Tokyo room", "Asia/Tokyo");
        openAllWeek(tokyo, "09:00", "18:00");
        String json = calendar(member, tokyo, "?from=2030-03-04&days=1");

        assertThat(JsonPath.<String>read(json, "$.timeZone")).isEqualTo("Asia/Tokyo");
        assertThat(JsonPath.<String>read(json, "$.days[0].startsAt")).isEqualTo("2030-03-03T15:00:00Z");
        assertThat(JsonPath.<String>read(json, "$.days[0].startOffset")).isEqualTo("+09:00");
        assertThat(JsonPath.<String>read(json, "$.days[0].available[0].startsAt")).isEqualTo("2030-03-04T00:00:00Z");
        assertThat(JsonPath.<Integer>read(json, "$.days[0].available[0].startMinute")).isEqualTo(540);
    }

    @Test
    void theSpringForwardWeekHasATwentyThreeHourDay() throws Exception {
        UUID ny = createResource(orgId, "NY room", "America/New_York");
        openAllWeek(ny, "00:00", "06:00");
        String json = calendar(member, ny, "?from=2027-03-08");

        assertThat(list(json, "$.days[*].lengthMinutes")).containsExactly(1440, 1440, 1440, 1440, 1440, 1440, 1380);
        assertThat(JsonPath.<String>read(json, "$.days[6].date")).isEqualTo("2027-03-14");
        assertThat(JsonPath.<String>read(json, "$.days[6].dstChange.type")).isEqualTo("GAP");
        assertThat(JsonPath.<Integer>read(json, "$.days[6].dstChange.atOffset")).isEqualTo(120);
        assertThat(JsonPath.<Integer>read(json, "$.days[6].available[0].endMinute")).isEqualTo(360);
        assertThat(JsonPath.<Integer>read(json, "$.days[6].available[0].endOffset")).as("five real hours").isEqualTo(300);
        assertThat(JsonPath.<String>read(json, "$.days[6].startOffset")).isEqualTo("-05:00");
        assertThat(JsonPath.<String>read(json, "$.days[6].endOffset")).isEqualTo("-04:00");
        assertThat(list(json, "$.days[?(@.dstChange != null)]")).hasSize(1);
    }

    @Test
    void theFallBackWeekHasATwentyFiveHourDay() throws Exception {
        UUID ny = createResource(orgId, "NY room", "America/New_York");
        openAllWeek(ny, "00:00", "06:00");
        String json = calendar(member, ny, "?from=2027-11-01");

        assertThat(list(json, "$.days[*].lengthMinutes")).containsExactly(1440, 1440, 1440, 1440, 1440, 1440, 1500);
        assertThat(JsonPath.<String>read(json, "$.days[6].dstChange.type")).isEqualTo("OVERLAP");
        assertThat(JsonPath.<Integer>read(json, "$.days[6].available[0].endOffset")).as("seven real hours").isEqualTo(420);
    }

    @Test
    void aReservationInTheRepeatedHourKeepsItsExactInstants() throws Exception {
        UUID ny = createResource(orgId, "NY room", "America/New_York");
        openAllWeek(ny, "00:00", "06:00");
        insertConfirmed(orgId, ny, memberId, java.time.Instant.parse("2027-11-07T04:30:00Z"), java.time.Instant.parse("2027-11-07T06:30:00Z"));
        String json = calendar(member, ny, "?from=2027-11-07&days=1");

        assertThat(JsonPath.<String>read(json, "$.days[0].reserved[0].startsAt")).isEqualTo("2027-11-07T04:30:00Z");
        assertThat(JsonPath.<String>read(json, "$.days[0].reserved[0].endsAt")).isEqualTo("2027-11-07T06:30:00Z");
        int start = JsonPath.read(json, "$.days[0].reserved[0].startOffset");
        int end = JsonPath.read(json, "$.days[0].reserved[0].endOffset");
        assertThat(end - start).isEqualTo(120);
    }

    @Test
    void berlinsRepeatedHourKeepsEachPassSeparateWithItsOwnInstantsAndOffsets() throws Exception {
        // Europe/Berlin, Sunday 2026-10-25: 03:00 CEST becomes 02:00 CET, so 02:00-03:00 happens twice.
        // Day starts 2026-10-24T22:00Z; the change is at 01:00Z = 180 elapsed minutes.
        UUID berlin = createResource(orgId, "Berlin room", "Europe/Berlin");
        openAllWeek(berlin, "00:00", "06:00");
        // first pass 02:00-02:30 (UTC+02:00) and second pass 02:30-03:00 (UTC+01:00)
        insertConfirmed(orgId, berlin, memberId, java.time.Instant.parse("2026-10-25T00:00:00Z"), java.time.Instant.parse("2026-10-25T00:30:00Z"));
        insertConfirmed(orgId, berlin, memberId, java.time.Instant.parse("2026-10-25T01:30:00Z"), java.time.Instant.parse("2026-10-25T02:00:00Z"));
        String json = calendar(member, berlin, "?from=2026-10-25&days=1");

        assertThat(JsonPath.<Integer>read(json, "$.days[0].lengthMinutes")).isEqualTo(1500);
        assertThat(JsonPath.<String>read(json, "$.days[0].startOffset")).isEqualTo("+02:00");
        assertThat(JsonPath.<String>read(json, "$.days[0].endOffset")).isEqualTo("+01:00");
        assertThat(JsonPath.<Integer>read(json, "$.days[0].dstChange.atOffset")).isEqualTo(180);
        assertThat(JsonPath.<Integer>read(json, "$.days[0].dstChange.shiftMinutes")).isEqualTo(60);

        // the two reservations have the SAME wall-clock look (02:xx) but different exact instants and elapsed positions
        assertThat(list(json, "$.days[0].reserved[*].startsAt")).containsExactly("2026-10-25T00:00:00Z", "2026-10-25T01:30:00Z");
        assertThat(list(json, "$.days[0].reserved[*].startOffset")).containsExactly(120, 210);
        assertThat(list(json, "$.days[0].reserved[*].endOffset")).containsExactly(150, 240);
        assertThat(list(json, "$.days[0].reserved[*].startMinute")).containsExactly(120, 150);

        // what is left is bookable in three exact pieces; the free half hour between them is the first pass 02:30-03:00
        assertThat(list(json, "$.days[0].available[*].startOffset")).containsExactly(0, 150, 240);
        assertThat(list(json, "$.days[0].available[*].endOffset")).containsExactly(120, 210, 420);
        assertThat(list(json, "$.days[0].available[*].startsAt")).containsExactly("2026-10-24T22:00:00Z", "2026-10-25T00:30:00Z", "2026-10-25T02:00:00Z");
        assertThat(list(json, "$.days[0].available[*].endsAt")).containsExactly("2026-10-25T00:00:00Z", "2026-10-25T01:30:00Z", "2026-10-25T05:00:00Z");
    }

    @Test
    void berlinsSpringForwardDayHasNoSecondPassAndNoNonexistentHour() throws Exception {
        // Europe/Berlin, Sunday 2027-03-28: 02:00 CET becomes 03:00 CEST (23-hour day, 02:00-03:00 does not exist)
        UUID berlin = createResource(orgId, "Berlin room", "Europe/Berlin");
        openAllWeek(berlin, "00:00", "06:00");
        String json = calendar(member, berlin, "?from=2027-03-28&days=1");

        assertThat(JsonPath.<Integer>read(json, "$.days[0].lengthMinutes")).isEqualTo(1380);
        assertThat(JsonPath.<String>read(json, "$.days[0].dstChange.type")).isEqualTo("GAP");
        assertThat(JsonPath.<Integer>read(json, "$.days[0].dstChange.atOffset")).isEqualTo(120);
        assertThat(JsonPath.<Integer>read(json, "$.days[0].available[0].endOffset")).as("five real hours of a 00:00-06:00 day").isEqualTo(300);
        assertThat(JsonPath.<Integer>read(json, "$.days[0].available[0].endMinute")).isEqualTo(360);
    }

    @Test
    void withoutADateTodayIsTodayInTheResourcesZone() throws Exception {
        UUID island = createResource(orgId, "Island", "Pacific/Kiritimati"); // UTC+14
        String json = calendar(member, island, "?days=1");
        assertThat(JsonPath.<String>read(json, "$.from")).isEqualTo(LocalDate.now(ZoneId.of("Pacific/Kiritimati")).toString());
    }

    // ---- status and authorization ----------------------------------------------------------------------------

    @Test
    void aResourceUnderMaintenanceShowsItsHoursButOffersNothing() throws Exception {
        openAllWeek(lab, "09:00", "17:00");
        setStatus(lab, ResourceStatus.UNDER_MAINTENANCE);
        String json = calendar(member, lab, "?from=2030-03-04");
        assertThat(JsonPath.<String>read(json, "$.resourceStatus")).isEqualTo("UNDER_MAINTENANCE");
        assertThat(list(json, "$.days[*].operating[*]")).hasSize(7);
        assertThat(list(json, "$.days[*].available[*]")).isEmpty();
    }

    @Test
    void anInactiveResourceIsHiddenFromMembersButNotFromAdministrators() throws Exception {
        openAllWeek(lab, "09:00", "17:00");
        setStatus(lab, ResourceStatus.INACTIVE);
        getAs(member, "/api/v1/resources/" + lab + "/calendar?from=2030-03-04").andExpect(status().isNotFound());
        String json = calendar(admin, lab, "?from=2030-03-04");
        assertThat(JsonPath.<String>read(json, "$.resourceStatus")).isEqualTo("INACTIVE");
        assertThat(list(json, "$.days[*].available[*]")).isEmpty();
    }

    @Test
    void outsidersAnonymousUsersAndFormerMembersAreRefused() throws Exception {
        String url = "/api/v1/resources/" + lab + "/calendar?from=2030-03-04";
        getAs(null, url).andExpect(status().isUnauthorized());

        UUID outsider = registerUser("outsider@cal.test");
        UUID otherOrg = createOrganization(outsider, "other-org");
        getAs(login("outsider@cal.test"), url).andExpect(status().isForbidden());
        getAs(login("outsider@cal.test"), "/api/v1/resources/" + UUID.randomUUID() + "/calendar").andExpect(status().isForbidden());
        assertThat(otherOrg).isNotNull();

        setMembership(orgId, memberId, Role.USER, MembershipStatus.INACTIVE);
        getAs(member, url).andExpect(status().isForbidden());
    }

    // ---- validation ------------------------------------------------------------------------------------------

    @Test
    void badParametersAreRejectedWithClearErrors() throws Exception {
        String base = "/api/v1/resources/" + lab + "/calendar";
        getAs(member, base + "?from=2030-03-04&days=0").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(containsString("1 to 14 days")));
        getAs(member, base + "?from=2030-03-04&days=15").andExpect(status().isBadRequest());
        getAs(member, base + "?from=2030-03-04&days=-3").andExpect(status().isBadRequest());
        getAs(member, base + "?from=2030-03-04&days=abc").andExpect(status().isBadRequest());
        getAs(member, base + "?from=banana").andExpect(status().isBadRequest());
        getAs(member, base + "?from=2030-13-45").andExpect(status().isBadRequest());
        getAs(member, base + "?from=1999-12-31").andExpect(status().isBadRequest());
        getAs(member, base + "?from=2100-12-30&days=7").andExpect(status().isBadRequest());
        getAs(member, base + "?from=2030-03-04&days=14").andExpect(status().isOk());
        getAs(member, "/api/v1/resources/not-a-uuid/calendar").andExpect(status().isBadRequest());
    }

    @Test
    void errorResponsesNeverExposeInternals() throws Exception {
        String body = getAs(member, "/api/v1/resources/" + lab + "/calendar?from=2030-03-04&days=99").andReturn().getResponse()
                .getContentAsString();
        assertThat(body).doesNotContain("Exception").doesNotContain("java.").doesNotContain("at com.");
    }
}
