package com.slotwise.campus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.TestPropertySource;

import com.slotwise.reservation.ReservationIntegrationTest;

/**
 * The opt-in guest-room provisioner on an EXISTING database: two illustrative rooms in each of the 16 hostels, exactly 32, no
 * duplicates, Hostels I and N untouched, and every other row of the database (non-hostel resources, bookings, waitlists, people)
 * byte-for-byte unchanged. The ordinary booking flows are exercised afterwards to prove they behave exactly as before.
 */
@TestPropertySource(properties = {
        "slotwise.campus.thapar-demo.enabled=true",
        "slotwise.campus.thapar-demo.password=correct-horse-battery",
        "slotwise.campus.hostel-rooms.enabled=true" })
class HostelRoomProvisionerIT extends ReservationIntegrationTest {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    @Autowired
    ThaparDemoSeeder seeder;
    @Autowired
    HostelRoomProvisioner provisioner;

    private int count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    private UUID resource(String name) {
        return jdbc.queryForObject("select id from resources where name = ?", UUID.class, name);
    }

    private static LocalDate openDay(int minDaysAhead) {
        LocalDate date = LocalDate.now(IST).plusDays(minDaysAhead);
        while (date.getDayOfWeek() == DayOfWeek.SUNDAY) {
            date = date.plusDays(1);
        }
        return date;
    }

    /** Leaves only the two original guest-room facilities (Hostels I and N), as the live database has them. */
    @BeforeEach
    void anExistingDatabaseWithOnlyHostelsIAndN() {
        seeder.seed();
        jdbc.update("delete from reservation_policies where resource_id in (select id from resources where category = 'Hostel guest room' "
                + "and name not like 'Ira Hall%' and name not like 'Ananta Hall%')");
        jdbc.update("delete from resources where category = 'Hostel guest room' and name not like 'Ira Hall%' and name not like 'Ananta Hall%'");
    }

    /** One hash per table over all rows that exist right now (hostel I/N rooms included), for a before/after comparison. */
    private Map<String, String> fingerprint() {
        Map<String, String> out = new java.util.TreeMap<>();
        for (String table : List.of("users", "organizations", "organization_members", "resources", "resource_schedules", "reservation_policies",
                "resource_manager_assignments", "reservations", "waitlist_entries", "notifications", "resource_maintenance")) {
            out.put(table, jdbc.queryForObject("select md5(coalesce(string_agg(t::text, '' order by t::text), '')) from " + table + " t", String.class));
        }
        return out;
    }

    @Test
    void itAddsExactlyTheMissingRoomsAndLeavesEverythingElseUntouched() {
        assertThat(count("select count(*) from resources")).as("the live starting point: 72 resources").isEqualTo(72);
        assertThat(count("select count(*) from resources where category = 'Hostel guest room'")).isEqualTo(4);
        Map<String, String> before = fingerprint();
        List<String> existingIds = jdbc.queryForList("select id::text from resources order by id", String.class);
        String oldResourceHash = jdbc.queryForObject("select md5(string_agg(t::text, '' order by t::text)) from resources t", String.class);

        HostelRoomProvisioner.Result first = provisioner.provision();

        assertThat(first.roomsCreated()).isEqualTo(28);
        assertThat(first.roomsAlreadyPresent()).isEqualTo(4);
        assertThat(count("select count(*) from resources where category = 'Hostel guest room'")).as("32 rooms").isEqualTo(32);
        assertThat(count("select count(*) from resources")).isEqualTo(100);
        assertThat(count("select count(distinct lower(name)) from resources")).as("no duplicate names").isEqualTo(100);
        assertThat(count("select count(*) from (select split_part(location, ' · ', 1) b from resources where category = 'Hostel guest room' group by 1 having count(*) <> 2) x"))
                .as("exactly two rooms in every one of the hostels").isZero();
        assertThat(count("select count(distinct split_part(location, ' · ', 1)) from resources where category = 'Hostel guest room'")).isEqualTo(16);
        // each new room is complete: capacity 2, Kolkata, seven opening days, the guest-room policy and the hostel office as manager
        assertThat(count("select count(*) from resources r where category = 'Hostel guest room' and (capacity <> 2 or time_zone <> 'Asia/Kolkata' "
                + "or (select count(*) from resource_schedules s where s.resource_id = r.id) <> 7 "
                + "or not exists (select 1 from reservation_policies p where p.resource_id = r.id and p.min_duration_minutes = 240 and p.max_duration_minutes = 1380 and p.max_active_per_user = 1) "
                + "or not exists (select 1 from resource_manager_assignments a join users u on u.id = a.user_id where a.resource_id = r.id and u.email = 'hostel.office@thapar.demo.test'))"))
                .isZero();
        // nothing booked, queued or notified for the new rooms
        assertThat(count("select count(*) from reservations where resource_id in (select id from resources where category = 'Hostel guest room')"))
                .as("no occupied slot or fake booking was created for any guest room").isZero();
        assertThat(count("select count(*) from waitlist_entries")).isZero();

        // every pre-existing row of every table is unchanged: only resources, schedules, policies and assignments grew
        Map<String, String> after = fingerprint();
        for (String table : List.of("users", "organizations", "organization_members", "reservations", "waitlist_entries", "notifications", "resource_maintenance")) {
            assertThat(after.get(table)).as(table + " unchanged").isEqualTo(before.get(table));
        }
        // the previously existing resources are identical row for row (the new ones are additions only)
        assertThat(jdbc.queryForObject("select md5(string_agg(t::text, '' order by t::text)) from resources t where id::text = any (?)", String.class,
                (Object) existingIds.toArray(new String[0]))).isEqualTo(oldResourceHash);

        HostelRoomProvisioner.Result second = provisioner.provision();
        assertThat(second.changedAnything()).as("a second run changes nothing").isFalse();
        assertThat(second.roomsAlreadyPresent()).isEqualTo(32);
        assertThat(count("select count(*) from resources where category = 'Hostel guest room'")).isEqualTo(32);
        assertThat(fingerprint()).isEqualTo(after);
        assertThat(provisioner.inspect()).last().isEqualTo("total guest rooms: 32 of 32");
    }

    @Test
    void theProvisionedRoomsAreIdenticalToWhatTheSeederCreatesForANewEnvironment() {
        provisioner.provision();
        List<String> provisioned = jdbc.queryForList("select name || '|' || category || '|' || location || '|' || capacity || '|' || time_zone || '|' || description "
                + "from resources where category = 'Hostel guest room' order by name", String.class);
        List<String> expected = HostelGuestRooms.all().stream().map(r -> r.name() + "|Hostel guest room|" + r.location() + "|2|Asia/Kolkata|" + r.description())
                .sorted().toList();
        assertThat(provisioned).containsExactlyInAnyOrderElementsOf(expected);
        assertThat(HostelGuestRooms.all()).hasSize(32);
        assertThat(HostelGuestRooms.HOSTELS.stream().map(HostelGuestRooms.Hostel::letter)).containsExactly("I", "N", "K", "L", "M", "J", "H", "D", "C", "O", "B", "E", "G", "F", "FRA", "FRG");
    }

    @Test
    void everyNewRoomIsReachableThroughTheExistingRequestWorkflowWithItsRulesAndNoticeIntact() throws Exception {
        provisioner.provision();
        MockHttpSession student = login("student.one@thapar.demo.test");
        LocalDate date = openDay(3);
        for (HostelGuestRooms.Room room : HostelGuestRooms.all()) {
            UUID id = resource(room.name());
            for (String page : new String[] { "/resources/" + id + "/availability", "/resources/" + id + "/book", "/resources/" + id + "/calendar" }) {
                mvc.perform(get(page).session(student)).andExpect(status().isOk())
                        .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().string(org.hamcrest.Matchers.containsString("Simulated request")));
            }
        }
        // rules still apply: a two-hour stay is below the four-hour minimum; an outsider cannot see the room; a valid stay is a normal booking with the notice
        UUID room = resource("Hostel K Guest Room 1 (illustrative)");
        book(student, room, date + "T10:00", date + "T12:00", UUID.randomUUID().toString()).andExpect(status().isUnprocessableEntity());
        registerUser("outsider@example.com");
        MockHttpSession outsider = login("outsider@example.com");
        mvc.perform(get("/resources/" + room + "/availability").session(outsider)).andExpect(status().isForbidden());
        UUID stay = bookOk(student, room, date + "T10:00", date + "T14:00");
        mvc.perform(get("/reservations/" + stay + "?booked=1").session(student)).andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().string(org.hamcrest.Matchers.containsString("is not a real booking")));
        // a second request for the same two-hour-overlapping time is refused: the second room is separate inventory
        book(student, room, date + "T12:00", date + "T16:00", UUID.randomUUID().toString()).andExpect(status().isUnprocessableEntity()); // max one active per user
        UUID second = resource("Hostel K Guest Room 2 (illustrative)");
        MockHttpSession two = login("student.two@thapar.demo.test");
        bookOk(two, second, date + "T10:00", date + "T14:00");
        assertThat(count("select count(*) from reservations where status = 'CONFIRMED'")).isEqualTo(2);
    }

    @Test
    void ordinaryBookingConflictCancellationAndWaitlistBehaveExactlyAsBefore() throws Exception {
        provisioner.provision();
        MockHttpSession one = login("student.one@thapar.demo.test");
        MockHttpSession two = login("student.two@thapar.demo.test");
        UUID seat = resource("Seat G-01");
        UUID gd = resource("GD Room G-1");
        LocalDate date = openDay(3);

        UUID booked = bookOk(one, seat, date + "T10:00", date + "T11:00");                                        // successful booking
        book(two, seat, date + "T10:00", date + "T11:00", UUID.randomUUID().toString()).andExpect(status().isConflict()); // unavailable slot
        postAs(two, "/api/v1/resources/" + seat + "/waitlist", json("start", date + "T10:00", "end", date + "T11:00")).andExpect(status().isCreated()); // waitlist on an occupied time
        assertThat(count("select count(*) from waitlist_entries where resource_id = ? and status = 'WAITING'", seat)).isEqualTo(1);
        postAs(one, "/api/v1/reservations/" + booked + "/cancel", json("reason", "regression check")).andExpect(status().isOk()); // cancellation
        // the freed time is offered to the waiter by the normal waitlist engine, not to a hostel flow
        assertThat(count("select count(*) from waitlist_entries where resource_id = ? and status in ('OFFERED','WAITING')", seat)).isEqualTo(1);
        // other ordinary resources book as before and are not hostel resources
        bookOk(one, gd, date + "T10:00", date + "T11:00");
        assertThat(count("select count(*) from resources where category <> 'Hostel guest room' and category ilike '%hostel%'")).isZero();
        assertThat(count("select count(*) from reservations r join resources x on x.id = r.resource_id where x.category = 'Hostel guest room'")).isZero();
    }
}
