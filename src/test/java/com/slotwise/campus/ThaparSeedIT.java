package com.slotwise.campus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.slotwise.organization.Role;
import com.slotwise.reservation.ReservationIntegrationTest;

/**
 * The Thapar demonstration organization: seeding (additive, idempotent, isolated), the Asia/Kolkata zone, seat-level and room
 * booking through the real booking engine, and resource-specific authorization.
 */
class ThaparSeedIT extends ReservationIntegrationTest {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    @Autowired
    PasswordEncoder encoder;
    @Autowired
    Environment environment;

    private ThaparDemoSeeder seeder(Environment env) {
        return new ThaparDemoSeeder(organizationRepository, memberRepository, userRepository, resourceRepository,
                scheduleRepository, policyRepository, assignmentRepository, encoder, env, PASSWORD, "admin@demo.test");
    }

    private ThaparDemoSeeder seeder() {
        return seeder(environment);
    }

    /** A date at least {@code minDaysAhead} ahead (Indian calendar) that is not a Sunday: the demo schedules close on Sundays. */
    private static LocalDate openDay(int minDaysAhead) {
        LocalDate date = LocalDate.now(IST).plusDays(minDaysAhead);
        while (date.getDayOfWeek() == DayOfWeek.SUNDAY) {
            date = date.plusDays(1);
        }
        return date;
    }

    /** A hash of every row that belongs to an organization (and the two demo users), to prove nothing about it changed. */
    private String fingerprint(UUID organization) {
        StringBuilder all = new StringBuilder();
        for (String sql : new String[] { "select * from organizations where id = '%1$s'", "select * from resources where organization_id = '%1$s'",
                "select * from reservations where organization_id = '%1$s'", "select * from organization_members where organization_id = '%1$s'",
                "select * from reservation_policies where resource_id in (select id from resources where organization_id = '%1$s')",
                "select * from resource_schedules where resource_id in (select id from resources where organization_id = '%1$s')",
                "select * from users where email in ('admin@demo.test', 'alice@demo.test')" }) {
            all.append(jdbc.queryForObject("select coalesce(md5(string_agg(t::text, '|' order by t::text)), 'none') from (" + sql.formatted(organization) + ") t",
                    String.class)).append(';');
        }
        return all.toString();
    }

    private UUID resource(String name) {
        return jdbc.queryForObject("select id from resources where name = ?", UUID.class, name);
    }

    private UUID thapar() {
        return jdbc.queryForObject("select id from organizations where slug = ?", UUID.class, ThaparDemoSeeder.SLUG);
    }

    private int count(String sql) {
        return jdbc.queryForObject(sql, Integer.class);
    }

    // ---- seeding -----------------------------------------------------------------------------------------

    @Test
    void seedingCreatesTheOrganizationInIndianTimeWithTheDocumentedInventory() {
        ThaparDemoSeeder.Result result = seeder().seed();

        assertThat(result.organizationCreated()).isTrue();
        assertThat(jdbc.queryForObject("select time_zone from organizations where slug = ?", String.class, ThaparDemoSeeder.SLUG))
                .isEqualTo("Asia/Kolkata");
        assertThat(count("select count(*) from resources where time_zone <> 'Asia/Kolkata'")).isZero();
        assertThat(count("select count(*) from resources")).isEqualTo(seeder().resourceNames().size());
        assertThat(count("select count(*) from resources where category = 'Library seat'")).isEqualTo(40); // 4 floors x 10
        assertThat(count("select count(*) from resources where category = 'Library seat' and capacity <> 1")).isZero();
        assertThat(count("select count(*) from resources where name like 'GD Room %'")).isEqualTo(13);   // library service page
        assertThat(jdbc.queryForObject("select capacity from resources where name = 'Library Seminar Hall'", Integer.class))
                .isEqualTo(80);                                                                              // published
        assertThat(count("select count(*) from resources where category = 'Hostel guest room'")).isEqualTo(32);
        assertThat(count("select count(*) from resources where name in ('LT101','LP-101','LP-102','LP-103','LP-110','LP-111')"))
                .isEqualTo(6);
        assertThat(count("select count(*) from resources where category = 'CSED lab'")).isEqualTo(5);
        // every resource has a schedule and a booking policy, and a responsible manager
        assertThat(count("select count(*) from resources r where not exists (select 1 from resource_schedules s where s.resource_id = r.id)")).isZero();
        assertThat(count("select count(*) from resources r where not exists (select 1 from reservation_policies p where p.resource_id = r.id)")).isZero();
        assertThat(count("select count(*) from resources r where not exists (select 1 from resource_manager_assignments a where a.resource_id = r.id)")).isZero();
        // illustrative or unconfirmed things say so in their own descriptions
        assertThat(count("select count(*) from resources where category = 'Library seat' and description like '%Illustrative%'")).isEqualTo(40);
        assertThat(count("select count(*) from resources where name like '%(illustrative)%' and description like '%Illustrative%'"))
                .isEqualTo(count("select count(*) from resources where name like '%(illustrative)%'"));
    }

    @Test
    void seedingTwiceChangesNothing() {
        seeder().seed();
        int orgs = count("select count(*) from organizations");
        int users = count("select count(*) from users");
        int members = count("select count(*) from organization_members");
        int resources = count("select count(*) from resources");
        int schedules = count("select count(*) from resource_schedules");
        int policies = count("select count(*) from reservation_policies");
        int assignments = count("select count(*) from resource_manager_assignments");

        ThaparDemoSeeder.Result again = seeder().seed();

        assertThat(again.changedAnything()).isFalse();
        assertThat(count("select count(*) from organizations")).isEqualTo(orgs);
        assertThat(count("select count(*) from users")).isEqualTo(users);
        assertThat(count("select count(*) from organization_members")).isEqualTo(members);
        assertThat(count("select count(*) from resources")).isEqualTo(resources);
        assertThat(count("select count(*) from resource_schedules")).isEqualTo(schedules);
        assertThat(count("select count(*) from reservation_policies")).isEqualTo(policies);
        assertThat(count("select count(*) from resource_manager_assignments")).isEqualTo(assignments);
    }

    @Test
    void seedingAddsToAnExistingDemoWithoutTouchingIt() throws Exception {
        UUID admin = registerUser("admin@demo.test");
        UUID demoOrg = createOrganization(admin, "demo-university");
        UUID lab = createResource(demoOrg, "Computer Lab 1", "Europe/Berlin");
        UUID alice = registerUser("alice@demo.test");
        addMember(demoOrg, alice, Role.USER);
        String passwordBefore = jdbc.queryForObject("select password_hash from users where email = 'admin@demo.test'", String.class);
        int demoMembers = count("select count(*) from organization_members where organization_id = '" + demoOrg + "'");
        insertConfirmed(demoOrg, lab, alice, java.time.Instant.parse("2031-05-14T09:00:00Z"), java.time.Instant.parse("2031-05-14T10:00:00Z"));
        String before = fingerprint(demoOrg);

        seeder().seed();

        assertThat(fingerprint(demoOrg)).as("every row of the existing organization, its resources, members, reservations and its users")
                .isEqualTo(before);

        assertThat(jdbc.queryForObject("select time_zone from organizations where id = ?", String.class, demoOrg)).isEqualTo("UTC");
        assertThat(jdbc.queryForObject("select name from resources where id = ?", String.class, lab)).isEqualTo("Computer Lab 1");
        assertThat(jdbc.queryForObject("select time_zone from resources where id = ?", String.class, lab)).isEqualTo("Europe/Berlin");
        assertThat(count("select count(*) from organization_members where organization_id = '" + demoOrg + "'")).isEqualTo(demoMembers);
        assertThat(count("select count(*) from resources where organization_id = '" + demoOrg + "'")).isEqualTo(1);
        // the existing administrator keeps their account and gains an administrator membership of the campus
        assertThat(jdbc.queryForObject("select password_hash from users where email = 'admin@demo.test'", String.class)).isEqualTo(passwordBefore);
        assertThat(jdbc.queryForObject("select role from organization_members where organization_id = ? and user_id = ?",
                String.class, thapar(), admin)).isEqualTo("ADMIN");
        assertThat(count("select count(*) from organization_members where user_id = '" + admin + "'")).isEqualTo(2);
        // alice is not a member of the campus, so she cannot see it
        MockHttpSession aliceSession = login("alice@demo.test");
        mvc.perform(get("/organizations/" + thapar() + "/campus").session(aliceSession)).andExpect(status().isForbidden());
        mvc.perform(get("/organizations/" + thapar() + "/campus-map").session(aliceSession)).andExpect(status().isForbidden());
    }

    @Test
    void theSeedRefusesToRunUnderTheProductionProfile() {
        MockEnvironment prod = new MockEnvironment();
        prod.setActiveProfiles("prod");

        assertThatThrownBy(() -> seeder(prod).seed()).isInstanceOf(IllegalStateException.class).hasMessageContaining("prod");
        assertThat(count("select count(*) from organizations")).isZero();
    }

    @Test
    void campusMembersCannotReachTheOtherOrganizationAndViceVersa() throws Exception {
        seeder().seed();
        UUID other = createOrganization(registerUser("owner@other.test"), "other-org");
        UUID otherResource = createResource(other, "Other Room");
        MockHttpSession student = login("student.one@thapar.demo.test");

        mvc.perform(get("/resources/" + otherResource + "/availability").session(student)).andExpect(status().isForbidden());
        mvc.perform(get("/organizations/" + other + "/campus").session(student)).andExpect(status().isForbidden());
        assertThat(count("select count(*) from resources where organization_id = '" + other + "'")).isEqualTo(1);
        MockHttpSession owner = login("owner@other.test");
        mvc.perform(get("/resources/" + resource("Seat G-01") + "/availability").session(owner)).andExpect(status().isForbidden());
    }

    // ---- bookings through the existing engine ------------------------------------------------------------

    @Test
    void oneSeatCanBeReservedWithoutBlockingTheFloorAndNeverTwiceForTheSameTime() throws Exception {
        seeder().seed();
        MockHttpSession one = login("student.one@thapar.demo.test");
        MockHttpSession two = login("student.two@thapar.demo.test");
        LocalDate date = openDay(2);
        UUID g01 = resource("Seat G-01");
        UUID g02 = resource("Seat G-02");

        UUID mine = bookOk(one, g01, date + "T10:00", date + "T11:00");

        // another student, the same seat, overlapping: refused by the database-backed rule
        book(two, g01, date + "T10:30", date + "T11:30", UUID.randomUUID().toString()).andExpect(status().isConflict());
        // the neighbouring seat on the same floor and time is unaffected: one seat, not the whole floor
        bookOk(two, g02, date + "T10:00", date + "T11:00");
        assertThat(confirmedCount(g01)).isEqualTo(1);
        assertThat(confirmedCount(g02)).isEqualTo(1);
        assertThat(overlappingPairs()).isZero();
        // the seat's own policy: one active reservation per person per seat
        book(one, g01, date + "T14:00", date + "T15:00", UUID.randomUUID().toString()).andExpect(status().is4xxClientError());
        assertThat(mine).isNotNull();
    }

    @Test
    void anInstantIsStoredForIndianLocalTimeAndShownAsIndianTime() throws Exception {
        seeder().seed();
        MockHttpSession student = login("student.one@thapar.demo.test");
        LocalDate date = openDay(2);

        UUID id = bookOk(student, resource("GD Room 2-1"), date + "T10:00", date + "T11:00");

        // 10:00 IST (UTC+05:30) is 04:30 UTC
        java.time.Instant stored = jdbc.queryForObject("select starts_at from reservations where id = ?", java.sql.Timestamp.class, id).toInstant();
        assertThat(stored).isEqualTo(java.time.ZonedDateTime.of(date, java.time.LocalTime.of(10, 0), IST).toInstant());
        assertThat(java.time.ZonedDateTime.ofInstant(stored, java.time.ZoneOffset.UTC).toLocalTime()).isEqualTo(java.time.LocalTime.of(4, 30));
        mvc.perform(get("/reservations/" + id).session(student)).andExpect(status().isOk())
                .andExpect(content().string(containsString(date + " 10:00 (Asia/Kolkata)")));
    }

    @Test
    void groupDiscussionRoomsAndTheSeminarHallFollowTheirOwnRules() throws Exception {
        seeder().seed();
        MockHttpSession student = login("student.one@thapar.demo.test");
        LocalDate date = openDay(2);

        // a GD room: 30-minute steps are allowed (a seat would need 60 minutes)
        bookOk(student, resource("GD Room 3-1"), date + "T09:00", date + "T09:30");
        book(student, resource("GD Room 3-2"), date + "T09:15", date + "T09:45", UUID.randomUUID().toString())
                .andExpect(status().is4xxClientError());                                  // off the 30-minute grid
        book(student, resource("GD Room 3-3"), date + "T09:00", date + "T12:00", UUID.randomUUID().toString())
                .andExpect(status().is4xxClientError());                                  // longer than the 2-hour cap
        // the seminar hall (80 seats): booked as a whole room, and needs more than a day's notice
        bookOk(student, resource("Library Seminar Hall"), date + "T10:00", date + "T12:00");
        assertThat(confirmedCount(resource("Library Seminar Hall"))).isEqualTo(1);
        assertThat(jdbc.queryForObject("select min_notice_minutes from reservation_policies where resource_id = ?", Integer.class,
                resource("Library Seminar Hall"))).isEqualTo(1440);
    }

    @Test
    void closedOnSundayAndOutsideOpeningHours() throws Exception {
        seeder().seed();
        MockHttpSession student = login("student.one@thapar.demo.test");
        LocalDate sunday = LocalDate.now(IST).plusDays(2);
        while (sunday.getDayOfWeek() != DayOfWeek.SUNDAY) {
            sunday = sunday.plusDays(1);
        }
        book(student, resource("Seat F1-01"), sunday + "T10:00", sunday + "T11:00", UUID.randomUUID().toString())
                .andExpect(status().is4xxClientError());
        LocalDate date = openDay(2);
        book(student, resource("Seat F1-02"), date + "T21:00", date + "T22:00", UUID.randomUUID().toString())
                .andExpect(status().is4xxClientError());
    }

    // ---- authorization -----------------------------------------------------------------------------------

    @Test
    void managersManageOnlyTheirOwnFacilitiesAndStudentsManageNothing() throws Exception {
        seeder().seed();
        MockHttpSession student = login("student.one@thapar.demo.test");
        MockHttpSession librarian = login("librarian@thapar.demo.test");
        MockHttpSession csed = login("csed.coordinator@thapar.demo.test");
        UUID gdRoom = resource("GD Room 2-2");
        UUID lab = resource("Programming Lab I (L007)");

        mvc.perform(get("/resources/" + gdRoom + "/maintenance").session(student)).andExpect(status().isForbidden());
        mvc.perform(get("/resources/" + gdRoom + "/maintenance").session(librarian)).andExpect(status().isOk());
        mvc.perform(get("/resources/" + gdRoom + "/maintenance").session(csed)).andExpect(status().isForbidden());
        mvc.perform(get("/resources/" + lab + "/maintenance").session(csed)).andExpect(status().isOk());
        mvc.perform(get("/resources/" + lab + "/maintenance").session(librarian)).andExpect(status().isForbidden());
        // a manager may look at who manages the lab but only an administrator gets the form to assign managers
        mvc.perform(get("/resources/" + lab + "/managers").session(csed)).andExpect(status().isOk())
                .andExpect(content().string(not(containsString("Assign a manager"))));
        MockHttpSession admin = login("admin@demo.test");
        mvc.perform(get("/resources/" + lab + "/managers").session(admin)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Assign a manager")));
        mvc.perform(get("/resources/" + lab + "/managers").session(student)).andExpect(status().isForbidden());
    }

    @Test
    void theGuestRoomIsLabelledAsASimulatedRequestEverywhereItIsShown() throws Exception {
        seeder().seed();
        MockHttpSession student = login("student.one@thapar.demo.test");
        UUID guestRoom = resource("Ira Hall Guest Room 1 (illustrative)");

        for (String page : new String[] { "/resources/" + guestRoom + "/availability", "/resources/" + guestRoom + "/book",
                "/resources/" + guestRoom + "/calendar" }) {
            mvc.perform(get(page).session(student)).andExpect(status().isOk())
                    .andExpect(content().string(containsString("Simulated request")))
                    .andExpect(content().string(containsString("subject to availability and approval")));
        }
        mvc.perform(get("/resources/" + resource("Seat G-03") + "/availability").session(student))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("Simulated request"))));
        // the confirmation / detail page of a guest-room booking says it too, so "confirmed" cannot be read as an approval
        LocalDate date = openDay(3);
        UUID stay = bookOk(student, guestRoom, date + "T10:00", date + "T14:00");
        mvc.perform(get("/reservations/" + stay + "?booked=1").session(student)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Simulated request")))
                .andExpect(content().string(containsString("is not a real booking")));
        UUID seatBooking = bookOk(student, resource("Seat G-03"), date + "T10:00", date + "T11:00");
        mvc.perform(get("/reservations/" + seatBooking).session(student)).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("Simulated request"))));
    }

    @Test
    void organizationApiReportsItsTimeZoneAndOldOrganizationsStayInUtc() throws Exception {
        UUID admin = registerUser("admin@demo.test");
        UUID demoOrg = createOrganization(admin, "demo-university");
        seeder().seed();
        MockHttpSession session = login("admin@demo.test");

        mvc.perform(get("/api/v1/organizations/" + demoOrg).session(session)).andExpect(status().isOk())
                .andExpect(content().string(containsString("\"timeZone\":\"UTC\"")));
        mvc.perform(get("/api/v1/organizations/" + thapar()).session(session)).andExpect(status().isOk())
                .andExpect(content().string(containsString("\"timeZone\":\"Asia/Kolkata\"")));
        // a new resource form defaults to the campus zone, not to UTC
        mvc.perform(get("/organizations/" + thapar() + "/resources/new").session(session)).andExpect(status().isOk())
                .andExpect(content().string(containsString("value=\"Asia/Kolkata\"")));
        mvc.perform(get("/organizations/" + demoOrg + "/resources/new").session(session)).andExpect(status().isOk())
                .andExpect(content().string(containsString("value=\"UTC\"")));
    }

    // ---- the audit additions ----------------------------------------------------------------------------

    @Test
    void theCatalogueAddsUpAndTheDatabaseAgreesCategoryByCategory() {
        seeder().seed();
        Map<String, Integer> byCategory = new TreeMap<>();
        jdbc.query("select category, count(*) from resources group by category",
                (org.springframework.jdbc.core.RowCallbackHandler) rs -> byCategory.put(rs.getString(1), rs.getInt(2)));

        assertThat(byCategory).containsExactlyInAnyOrderEntriesOf(Map.of("Library seat", 40, "Library discussion room", 14,
                "Seminar hall", 1, "Lecture theatre", 1, "Lecture room", 5, "CSED lab", 5, "ELC space", 2, "Hostel guest room", 32));
        // 40 + (13 GD rooms + 1 practice room) + 1 + 1 + 5 + 5 + 2 + 32 (two guest rooms in each of the 16 hostels)
        assertThat(byCategory.values().stream().mapToInt(Integer::intValue).sum()).isEqualTo(100);
        assertThat(count("select count(*) from resources")).isEqualTo(seeder().resourceNames().size()).isEqualTo(100);
        assertThat(count("select count(distinct lower(name)) from resources")).isEqualTo(100);
        // everything belongs to the Thapar organization
        assertThat(count("select count(*) from resources where organization_id <> '" + thapar() + "'")).isZero();
        // accounts and memberships: the administrator (created here because the database was empty) + 5 managers + 3 students
        assertThat(count("select count(*) from users")).isEqualTo(9);
        assertThat(count("select count(*) from organization_members")).isEqualTo(9);
        assertThat(count("select count(*) from organization_members where role = 'ADMIN'")).isEqualTo(1);
        assertThat(count("select count(*) from organization_members where role = 'RESOURCE_MANAGER'")).isEqualTo(5);
        assertThat(count("select count(*) from organization_members where role = 'USER'")).isEqualTo(3);
        // one policy and one manager per resource; weekly opening rows: 40x6 + 13x6 + 6 + 6 + 6x6 + 5x6 + 2x5 + 32x7
        assertThat(count("select count(*) from reservation_policies")).isEqualTo(100);
        assertThat(count("select count(*) from resource_manager_assignments")).isEqualTo(100);
        assertThat(count("select count(*) from resource_schedules")).isEqualTo(630);
        // every manager is assigned only within the Thapar organization (the database also enforces it)
        assertThat(count("select count(*) from resource_manager_assignments where organization_id <> '" + thapar() + "'")).isZero();
    }

    @Test
    void sixPeopleRacingForOneSeatProduceExactlyOneBookingAndNoOverlap() throws Exception {
        seeder().seed();
        LocalDate date = openDay(2);
        UUID seat = resource("Seat F3-05");
        List<MockHttpSession> sessions = List.of(login("student.one@thapar.demo.test"), login("student.two@thapar.demo.test"),
                login("student.three@thapar.demo.test"), login("librarian@thapar.demo.test"),
                login("csed.coordinator@thapar.demo.test"), login("hostel.office@thapar.demo.test"));
        ExecutorService pool = Executors.newFixedThreadPool(sessions.size());
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Integer>> results = new java.util.ArrayList<>();
            for (MockHttpSession session : sessions) {
                results.add(pool.submit(() -> {
                    start.await();
                    return book(session, seat, date + "T10:00", date + "T11:00", UUID.randomUUID().toString()).andReturn()
                            .getResponse().getStatus();
                }));
            }
            start.countDown();
            int created = 0;
            int conflicts = 0;
            for (Future<Integer> result : results) {
                int code = result.get(60, java.util.concurrent.TimeUnit.SECONDS);
                if (code == 201) {
                    created++;
                } else if (code == 409) {
                    conflicts++;
                }
            }
            assertThat(created).as("created").isEqualTo(1);
            assertThat(conflicts).as("conflicts").isEqualTo(sessions.size() - 1);
        } finally {
            pool.shutdownNow();
        }
        assertThat(confirmedCount(seat)).isEqualTo(1);
        assertThat(overlappingPairs()).isZero();
    }

    @Test
    void anOutsiderCannotReachThaparByManipulatingIdsOrUrls() throws Exception {
        seeder().seed();
        UUID otherOwner = registerUser("owner@other.test");
        createOrganization(otherOwner, "other-org");
        MockHttpSession outsider = login("owner@other.test");
        MockHttpSession student = login("student.one@thapar.demo.test");
        LocalDate date = openDay(2);
        UUID seat = resource("Seat G-04");
        UUID mine = bookOk(student, seat, date + "T10:00", date + "T11:00");

        book(outsider, seat, date + "T12:00", date + "T13:00", UUID.randomUUID().toString()).andExpect(status().is4xxClientError());
        assertThat(confirmedCount(seat)).isEqualTo(1);
        for (String url : new String[] { "/api/v1/resources/" + seat, "/api/v1/resources/" + seat + "/calendar",
                "/api/v1/reservations/" + mine, "/reservations/" + mine, "/resources/" + seat + "/calendar",
                "/resources/" + seat + "/maintenance", "/organizations/" + thapar() + "/campus-map",
                "/organizations/" + thapar() + "/resources", "/organizations/" + thapar() + "/members" }) {
            int code = mvc.perform(get(url).session(outsider)).andReturn().getResponse().getStatus();
            assertThat(code).as(url).isIn(403, 404);
        }
        // a member of Thapar cannot cancel another person's booking either
        MockHttpSession other = login("student.two@thapar.demo.test");
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/reservations/" + mine + "/cancel")
                .session(other).with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf())
                .contentType("application/json").content("{}")).andExpect(status().isForbidden());
        assertThat(confirmedCount(seat)).isEqualTo(1);
    }

    @Test
    void guestRoomBookingsStayInsideOneIndianCalendarDayAndAdjacentDaysDoNotCollide() throws Exception {
        seeder().seed();
        MockHttpSession one = login("student.one@thapar.demo.test");
        MockHttpSession two = login("student.two@thapar.demo.test");
        LocalDate date = openDay(3);
        UUID room = resource("Ira Hall Guest Room 1 (illustrative)");

        // documented limitation: the engine cannot span midnight, because opening hours are per calendar day
        book(one, room, date + "T22:00", date.plusDays(1) + "T02:00", UUID.randomUUID().toString())
                .andExpect(status().isUnprocessableEntity());
        assertThat(confirmedCount(room)).isZero();

        UUID evening = bookOk(one, room, date + "T19:00", date + "T23:00");                 // 19:00 IST is 13:30 UTC
        UUID morning = bookOk(two, room, date.plusDays(1) + "T00:00", date.plusDays(1) + "T04:00"); // starts at the next midnight
        java.time.Instant eveningStart = jdbc.queryForObject("select starts_at from reservations where id = ?", java.sql.Timestamp.class, evening).toInstant();
        java.time.Instant eveningEnd = jdbc.queryForObject("select ends_at from reservations where id = ?", java.sql.Timestamp.class, evening).toInstant();
        java.time.Instant morningStart = jdbc.queryForObject("select starts_at from reservations where id = ?", java.sql.Timestamp.class, morning).toInstant();
        assertThat(eveningStart).isEqualTo(java.time.ZonedDateTime.of(date, java.time.LocalTime.of(19, 0), IST).toInstant());
        assertThat(java.time.ZonedDateTime.ofInstant(eveningStart, java.time.ZoneOffset.UTC).toLocalTime()).isEqualTo(java.time.LocalTime.of(13, 30));
        assertThat(java.time.Duration.between(eveningEnd, morningStart)).as("one hour between 23:00 and the next midnight").isEqualTo(java.time.Duration.ofHours(1));
        // overlap inside the same day is refused, across the stored UTC date line too
        MockHttpSession three = login("student.three@thapar.demo.test");   // a third person, so the per-person limit is not what refuses it
        book(three, room, date + "T18:00", date + "T22:00", UUID.randomUUID().toString()).andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("select max_duration_minutes from reservation_policies where resource_id = ?", Integer.class, room))
                .as("23 hours, the longest block that fits one calendar day").isEqualTo(1380);
        assertThat(overlappingPairs()).isZero();
    }

    @Test
    void aBookingEarlyInTheIndianMorningBelongsToThatIndianDayEvenThoughItsUtcDateIsEarlier() throws Exception {
        seeder().seed();
        MockHttpSession student = login("student.one@thapar.demo.test");
        LocalDate date = openDay(3);
        UUID room = resource("Ananta Hall Guest Room 1 (illustrative)");

        bookOk(student, room, date + "T03:00", date + "T07:00");   // 03:00 IST is 21:30 UTC on the previous day

        mvc.perform(get("/resources/" + room + "/book?date=" + date).session(student)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Already reserved")))
                .andExpect(content().string(containsString("03:00 \u2013 07:00")))
                .andExpect(content().string(containsString("Asia/Kolkata")));
        mvc.perform(get("/resources/" + room + "/book?date=" + date.minusDays(1)).session(student)).andExpect(status().isOk())
                .andExpect(content().string(not(containsString("03:00 \u2013 07:00"))));
    }

    @Test
    void anOfferNotificationNamesIndianTimeAndTheZone() throws Exception {
        seeder().seed();
        MockHttpSession one = login("student.one@thapar.demo.test");
        MockHttpSession two = login("student.two@thapar.demo.test");
        LocalDate date = openDay(2);
        UUID seat = resource("Seat F1-05");
        UUID booked = bookOk(one, seat, date + "T10:00", date + "T11:00");
        postAs(two, "/api/v1/resources/" + seat + "/waitlist", json("start", date + "T10:00", "end", date + "T11:00"))
                .andExpect(status().isCreated());

        postAs(one, "/api/v1/reservations/" + booked + "/cancel", "{}").andExpect(status().isOk());

        mvc.perform(get("/notifications").session(two)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Seat F1-05: " + date + " 10:00 to " + date + " 11:00 (Asia/Kolkata)")))
                .andExpect(content().string(containsString("(Asia/Kolkata). Accept it to confirm")));
    }
}
