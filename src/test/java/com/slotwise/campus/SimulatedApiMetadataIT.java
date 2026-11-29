package com.slotwise.campus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.TestPropertySource;

import com.jayway.jsonpath.JsonPath;
import com.slotwise.reservation.ReservationIntegrationTest;

/**
 * The JSON API tells clients which reservations and waitlist entries belong to a simulated facility (a hostel guest room),
 * without touching the stored status that drives conflict protection. {@code status} stays exactly as before; {@code simulated}
 * and {@code displayStatus} are additive and derived from the resource's category on the server.
 */
@TestPropertySource(properties = {
        "slotwise.campus.thapar-demo.enabled=true",
        "slotwise.campus.thapar-demo.password=correct-horse-battery" })
class SimulatedApiMetadataIT extends ReservationIntegrationTest {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    @Autowired
    ThaparDemoSeeder seeder;

    private UUID resource(String name) {
        return jdbc.queryForObject("select id from resources where name = ?", UUID.class, name);
    }

    private static LocalDate weekday(int minDaysAhead) {
        LocalDate date = LocalDate.now(IST).plusDays(minDaysAhead);
        while (date.getDayOfWeek() == DayOfWeek.SATURDAY || date.getDayOfWeek() == DayOfWeek.SUNDAY) {
            date = date.plusDays(1);
        }
        return date;
    }

    private String body(org.springframework.test.web.servlet.ResultActions actions) throws Exception {
        return actions.andReturn().getResponse().getContentAsString();
    }

    private String field(String body, String path) {
        Object value = JsonPath.read(body, path);
        return String.valueOf(value);
    }

    @Test
    void aGuestRoomReservationReportsItsRealStatusAndIsMarkedSimulatedEverywhereItIsReturned() throws Exception {
        seeder.seed();
        MockHttpSession student = login("student.one@thapar.demo.test");
        UUID room = resource("Hostel K Guest Room 1 (illustrative)");
        LocalDate date = weekday(3);

        String created = body(book(student, room, date + "T10:00", date + "T14:00", UUID.randomUUID().toString()).andExpect(status().isCreated()));
        assertThat(field(created, "$.status")).as("stored status unchanged").isEqualTo("CONFIRMED");
        assertThat(field(created, "$.simulated")).isEqualTo("true");
        assertThat(field(created, "$.displayStatus")).isEqualTo("SIMULATED REQUEST");
        String id = field(created, "$.id");

        // detail, my list and the manager's resource list agree
        String detail = body(getAs(student, "/api/v1/reservations/" + id).andExpect(status().isOk()));
        assertThat(field(detail, "$.status")).isEqualTo("CONFIRMED");
        assertThat(field(detail, "$.simulated")).isEqualTo("true");
        assertThat(field(detail, "$.displayStatus")).isEqualTo("SIMULATED REQUEST");
        String mine = body(getAs(student, "/api/v1/reservations/me?view=ALL").andExpect(status().isOk()));
        assertThat(field(mine, "$.content[0].status")).isEqualTo("CONFIRMED");
        assertThat(field(mine, "$.content[0].simulated")).isEqualTo("true");
        assertThat(field(mine, "$.content[0].displayStatus")).isEqualTo("SIMULATED REQUEST");
        MockHttpSession office = login("hostel.office@thapar.demo.test");
        String managed = body(getAs(office, "/api/v1/resources/" + room + "/reservations?view=ALL").andExpect(status().isOk()));
        assertThat(field(managed, "$.content[0].status")).isEqualTo("CONFIRMED");
        assertThat(field(managed, "$.content[0].simulated")).isEqualTo("true");
        // the original fields are all still there, so an existing client keeps working
        for (String field : new String[] { "id", "organizationId", "resourceId", "resourceName", "timeZone", "userId", "userName", "startsAt", "endsAt",
                "startsAtLocal", "endsAtLocal", "status", "createdAt", "canCancel" }) {
            assertThat((Object) JsonPath.read(detail, "$." + field)).as(field).isNotNull();
        }
        // the database keeps the real thing: a normal CONFIRMED reservation that protects the time
        assertThat(jdbc.queryForObject("select status from reservations where id = ?::uuid", String.class, id)).isEqualTo("CONFIRMED");

        String cancelled = body(postAs(student, "/api/v1/reservations/" + id + "/cancel", json("reason", "api check")).andExpect(status().isOk()));
        assertThat(field(cancelled, "$.status")).isEqualTo("CANCELLED");
        assertThat(field(cancelled, "$.simulated")).isEqualTo("true");
        assertThat(field(cancelled, "$.displayStatus")).isEqualTo("CANCELLED (SIMULATED)");
    }

    @Test
    void anOrdinaryReservationKeepsItsStatusAndCarriesNoSimulationLabel() throws Exception {
        seeder.seed();
        MockHttpSession student = login("student.one@thapar.demo.test");
        LocalDate date = weekday(4);
        for (String name : new String[] { "Seat G-01", "GD Room G-1", "LT101", "LP-101", "Programming Lab I (L007)", "ELC Project Room A (illustrative)" }) {
            String created = body(book(student, resource(name), date + "T10:00", date + "T11:00", UUID.randomUUID().toString()).andExpect(status().isCreated()));
            assertThat(field(created, "$.status")).as(name).isEqualTo("CONFIRMED");
            assertThat(field(created, "$.simulated")).as(name).isEqualTo("false");
            assertThat(field(created, "$.displayStatus")).as(name).isEqualTo("CONFIRMED");
            assertThat(created).as(name + " has no simulation wording").doesNotContain("SIMULATED");
            String id = field(created, "$.id");
            String detail = body(getAs(student, "/api/v1/reservations/" + id).andExpect(status().isOk()));
            assertThat(field(detail, "$.displayStatus")).isEqualTo("CONFIRMED");
        }
        String list = body(getAs(student, "/api/v1/reservations/me?view=ALL").andExpect(status().isOk()));
        assertThat(list).doesNotContain("SIMULATED");
        // an occupied time is still refused with a conflict, and cancellation keeps its plain status
        MockHttpSession two = login("student.two@thapar.demo.test");
        book(two, resource("Seat G-01"), date + "T10:00", date + "T11:00", UUID.randomUUID().toString()).andExpect(status().isConflict());
        UUID seatBooking = jdbc.queryForObject("select r.id from reservations r join resources x on x.id = r.resource_id where x.name = 'Seat G-01'", UUID.class);
        String cancelled = body(postAs(student, "/api/v1/reservations/" + seatBooking + "/cancel", json("reason", "check")).andExpect(status().isOk()));
        assertThat(field(cancelled, "$.status")).isEqualTo("CANCELLED");
        assertThat(field(cancelled, "$.displayStatus")).isEqualTo("CANCELLED");
        assertThat(field(cancelled, "$.simulated")).isEqualTo("false");
    }

    @Test
    void guestRoomWaitlistEntriesQueueItemsOffersAndAcceptedReservationsAreMarkedSimulated() throws Exception {
        seeder.seed();
        MockHttpSession one = login("student.one@thapar.demo.test");
        MockHttpSession two = login("student.two@thapar.demo.test");
        UUID room = resource("Hostel B Guest Room 1 (illustrative)");
        LocalDate date = weekday(3);
        UUID held = bookOk(one, room, date + "T10:00", date + "T14:00");

        String joined = body(postAs(two, "/api/v1/resources/" + room + "/waitlist", json("start", date + "T10:00", "end", date + "T14:00")).andExpect(status().isCreated()));
        assertThat(field(joined, "$.status")).isEqualTo("WAITING");
        assertThat(field(joined, "$.simulated")).isEqualTo("true");
        assertThat(field(joined, "$.displayStatus")).isEqualTo("WAITING (SIMULATED)");
        String mine = body(getAs(two, "/api/v1/waitlist/me").andExpect(status().isOk()));
        assertThat(field(mine, "$.content[0].simulated")).isEqualTo("true");
        MockHttpSession office = login("hostel.office@thapar.demo.test");
        String queue = body(getAs(office, "/api/v1/resources/" + room + "/waitlist").andExpect(status().isOk()));
        assertThat(field(queue, "$.content[0].status")).isEqualTo("WAITING");
        assertThat(field(queue, "$.content[0].simulated")).isEqualTo("true");
        assertThat(field(queue, "$.content[0].displayStatus")).isEqualTo("WAITING (SIMULATED)");
        assertThat(queue).as("the queue still identifies nobody").doesNotContain("student.two").doesNotContain("userName").doesNotContain("userId");

        postAs(one, "/api/v1/reservations/" + held + "/cancel", json("reason", "free it")).andExpect(status().isOk());
        String entryId = jdbc.queryForObject("select id::text from waitlist_entries where status = 'OFFERED'", String.class);
        String offer = body(getAs(two, "/api/v1/waitlist/" + entryId).andExpect(status().isOk()));
        assertThat(field(offer, "$.status")).isEqualTo("OFFERED");
        assertThat(field(offer, "$.displayStatus")).isEqualTo("OFFERED (SIMULATED)");
        String accepted = body(postAs(two, "/api/v1/waitlist/" + entryId + "/accept", "{}").andExpect(status().isOk()));
        assertThat(field(accepted, "$.status")).isEqualTo("CONFIRMED");
        assertThat(field(accepted, "$.simulated")).isEqualTo("true");
        assertThat(field(accepted, "$.displayStatus")).isEqualTo("SIMULATED REQUEST");
    }

    @Test
    void ordinaryWaitlistResponsesAreUnaffectedAndFifoStillHolds() throws Exception {
        seeder.seed();
        MockHttpSession one = login("student.one@thapar.demo.test");
        MockHttpSession two = login("student.two@thapar.demo.test");
        MockHttpSession three = login("student.three@thapar.demo.test");
        UUID gd = resource("GD Room G-1");
        LocalDate date = weekday(4);
        UUID held = bookOk(one, gd, date + "T10:00", date + "T11:00");

        String first = body(postAs(two, "/api/v1/resources/" + gd + "/waitlist", json("start", date + "T10:00", "end", date + "T11:00")).andExpect(status().isCreated()));
        postAs(three, "/api/v1/resources/" + gd + "/waitlist", json("start", date + "T10:00", "end", date + "T11:00")).andExpect(status().isCreated());
        assertThat(field(first, "$.simulated")).isEqualTo("false");
        assertThat(field(first, "$.displayStatus")).isEqualTo("WAITING");
        assertThat(first).doesNotContain("SIMULATED");
        MockHttpSession admin = login("hostel.office@thapar.demo.test"); // not a manager of the GD room: use the librarian
        MockHttpSession librarian = login("librarian@thapar.demo.test");
        String queue = body(getAs(librarian, "/api/v1/resources/" + gd + "/waitlist").andExpect(status().isOk()));
        assertThat(field(queue, "$.content[0].order")).isEqualTo("1");
        assertThat(field(queue, "$.content[1].order")).isEqualTo("2");
        assertThat(field(queue, "$.content[0].simulated")).isEqualTo("false");
        assertThat(queue).doesNotContain("SIMULATED");
        assertThat(jdbc.queryForList("select u.email from waitlist_entries w join users u on u.id = w.user_id where w.resource_id = ? order by w.created_at, w.id", String.class, gd))
                .containsExactly("student.two@thapar.demo.test", "student.three@thapar.demo.test");

        postAs(one, "/api/v1/reservations/" + held + "/cancel", json("reason", "free it")).andExpect(status().isOk());
        String entryId = jdbc.queryForObject("select id::text from waitlist_entries where status = 'OFFERED'", String.class);
        assertThat(jdbc.queryForObject("select u.email from waitlist_entries w join users u on u.id = w.user_id where w.id = ?::uuid", String.class, entryId))
                .as("the offer goes to the first in line").isEqualTo("student.two@thapar.demo.test");
        String offer = body(getAs(two, "/api/v1/waitlist/" + entryId).andExpect(status().isOk()));
        assertThat(field(offer, "$.displayStatus")).isEqualTo("OFFERED");
        assertThat(field(offer, "$.simulated")).isEqualTo("false");
        String accepted = body(postAs(two, "/api/v1/waitlist/" + entryId + "/accept", "{}").andExpect(status().isOk()));
        assertThat(field(accepted, "$.displayStatus")).isEqualTo("CONFIRMED");
        assertThat(field(accepted, "$.simulated")).isEqualTo("false");
        assertThat(admin).isNotNull();
    }

    @Test
    void theCalendarAndAvailabilityEndpointsExposeNoReservationStatusSoNothingElseNeedsALabel() throws Exception {
        seeder.seed();
        MockHttpSession student = login("student.one@thapar.demo.test");
        UUID room = resource("Hostel K Guest Room 1 (illustrative)");
        LocalDate date = weekday(3);
        bookOk(student, room, date + "T10:00", date + "T14:00");
        String calendar = body(getAs(student, "/api/v1/resources/" + room + "/calendar?from=" + date).andExpect(status().isOk()));
        assertThat(calendar).doesNotContain("CONFIRMED").doesNotContain("\"status\"");
        String availability = body(getAs(student, "/api/v1/resources/" + room + "/availability?date=" + date).andExpect(status().isOk()));
        assertThat(availability).doesNotContain("CONFIRMED");
    }
}
