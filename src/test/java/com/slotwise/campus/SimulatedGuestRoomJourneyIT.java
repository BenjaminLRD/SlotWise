package com.slotwise.campus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MvcResult;

import com.slotwise.reservation.ReservationIntegrationTest;

/**
 * The guest-room request journey, page by page, and the proof that nothing else moved. A hostel guest room runs through the
 * ordinary booking engine (so the reservation status stays CONFIRMED and conflicts are enforced for real), but everything a
 * user reads says SIMULATED REQUEST, in every step. Ordinary resources keep their exact wording, labels and behaviour.
 */
@TestPropertySource(properties = {
        "slotwise.campus.thapar-demo.enabled=true",
        "slotwise.campus.thapar-demo.password=correct-horse-battery" })
class SimulatedGuestRoomJourneyIT extends ReservationIntegrationTest {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    @Autowired
    ThaparDemoSeeder seeder;
    @Autowired
    org.springframework.context.ApplicationContext context;

    private UUID resource(String name) {
        return jdbc.queryForObject("select id from resources where name = ?", UUID.class, name);
    }

    private int count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    /** A Monday to Friday date at least {@code minDaysAhead} ahead in India (every demo schedule is open then). */
    private static LocalDate weekday(int minDaysAhead) {
        LocalDate date = LocalDate.now(IST).plusDays(minDaysAhead);
        while (date.getDayOfWeek() == DayOfWeek.SATURDAY || date.getDayOfWeek() == DayOfWeek.SUNDAY) {
            date = date.plusDays(1);
        }
        return date;
    }

    private MvcResult submit(MockHttpSession session, UUID resource, LocalDate date, String from, String until) throws Exception {
        return mvc.perform(post("/resources/" + resource + "/book").session(session).with(csrf()).param("date", date.toString())
                .param("start", from).param("end", until).param("idempotencyKey", UUID.randomUUID().toString())).andReturn();
    }

    private String page(MockHttpSession session, String url) throws Exception {
        return mvc.perform(get(url).session(session)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    private static String flash(MvcResult result) {
        Object success = result.getFlashMap().get("success");
        return success == null ? "" : success.toString();
    }

    @Test
    void aGuestRoomRequestIsSimulatedOnEveryStepAndNeverReadsAsAConfirmedHostelBooking() throws Exception {
        seeder.seed();
        MockHttpSession student = login("student.one@thapar.demo.test");
        UUID room = resource("Hostel K Guest Room 1 (illustrative)");
        LocalDate date = weekday(3);

        // before submitting: the simulation is stated on the availability page, the form and the calendar, and the action says so
        for (String url : new String[] { "/resources/" + room, "/resources/" + room + "/availability", "/resources/" + room + "/book",
                "/resources/" + room + "/calendar", "/resources/" + room + "/waitlist/join" }) {
            assertThat(page(student, url)).as(url).contains("Simulated request").contains("does not contact the hostel office")
                    .contains("is not a real booking");
        }
        String form = page(student, "/resources/" + room + "/book");
        assertThat(form).contains("Submit simulated request").doesNotContain("Confirm reservation");
        String calendar = page(student, "/resources/" + room + "/calendar");
        assertThat(calendar).contains("data-simulated=\"true\"").contains("Submit simulated request").contains("Your simulated request")
                .doesNotContain("Confirm booking");

        // submitting: a redirect to the record, with a simulated outcome rather than "Your reservation is confirmed."
        MvcResult done = submit(student, room, date, "10:00", "14:00");
        assertThat(done.getResponse().getStatus()).isEqualTo(302);
        assertThat(flash(done)).contains("Simulated request recorded").contains("Nothing was sent to the hostel office")
                .doesNotContain("Your reservation is confirmed");
        String detailUrl = done.getResponse().getRedirectedUrl();
        String detail = mvc.perform(get(detailUrl).session(student).flashAttrs(done.getFlashMap())).andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString();
        assertThat(detail).contains("SIMULATED REQUEST").contains("Simulated request, not a hostel booking").contains("no accommodation is")
                .contains("Requested by").contains("Cancel this simulated request").contains("Submit another simulated request")
                .doesNotContain(">CONFIRMED<").doesNotContain("Book again").doesNotContain("Your reservation is confirmed");
        assertThat(page(student, detailUrl + "?booked=1")).contains("Simulated request recorded").doesNotContain("Your reservation is confirmed");

        // the list of my reservations labels it too
        String list = page(student, "/reservations?view=ALL");
        assertThat(list).contains("SIMULATED REQUEST").doesNotContain(">CONFIRMED<");
        // the manager's list for the resource carries the notice and the label
        MockHttpSession office = login("hostel.office@thapar.demo.test");
        assertThat(page(office, "/resources/" + room + "/reservations")).contains("Simulated request").contains("SIMULATED REQUEST");

        // integrity: the record is a normal CONFIRMED reservation (conflict protection is real), only its presentation is simulated
        assertThat(count("select count(*) from reservations where resource_id = ? and status = 'CONFIRMED'", room)).isEqualTo(1);
        MockHttpSession two = login("student.two@thapar.demo.test");
        assertThat(submit(two, room, date, "10:00", "14:00").getResponse().getStatus()).as("an occupied time is refused").isEqualTo(200);
        assertThat(count("select count(*) from reservations where resource_id = ?", room)).isEqualTo(1);

        // cancelling it is worded as a simulated request and the list says so
        UUID reservation = jdbc.queryForObject("select id from reservations where resource_id = ?", UUID.class, room);
        MvcResult cancel = mvc.perform(post("/reservations/" + reservation + "/cancel").session(student).with(csrf()).param("reason", "demo"))
                .andReturn();
        assertThat(flash(cancel)).contains("simulated request was cancelled");
        assertThat(page(student, "/reservations?view=ALL")).contains("CANCELLED (SIMULATED)");
    }

    @Test
    void waitlistOffersAndAcceptanceForAGuestRoomSayTheyAreSimulatedToo() throws Exception {
        seeder.seed();
        MockHttpSession one = login("student.one@thapar.demo.test");
        MockHttpSession two = login("student.two@thapar.demo.test");
        UUID room = resource("Hostel B Guest Room 1 (illustrative)");
        LocalDate date = weekday(3);
        UUID held = bookOk(one, room, date + "T10:00", date + "T14:00");
        postAs(two, "/api/v1/resources/" + room + "/waitlist", json("start", date + "T10:00", "end", date + "T14:00")).andExpect(status().isCreated());
        postAs(one, "/api/v1/reservations/" + held + "/cancel", json("reason", "demo")).andExpect(status().isOk());

        // the freed time was offered by the normal waitlist engine; the notification says it is a demonstration
        String message = jdbc.queryForObject("select n.message from notifications n join users u on u.id = n.user_id where u.email = 'student.two@thapar.demo.test' and n.type = 'WAITLIST_OFFER'", String.class);
        assertThat(message).contains("Hostel B Guest Room 1").contains("Simulated request: this is a demonstration, not a real hostel approval.");
        UUID entry = jdbc.queryForObject("select id from waitlist_entries where status = 'OFFERED'", UUID.class);
        assertThat(page(two, "/waitlist/" + entry)).contains("Accept the simulated offer").contains("Simulated request").doesNotContain("Accept and confirm reservation");
        assertThat(page(two, "/waitlist")).contains("Simulated: not a real hostel approval");
        MvcResult accepted = mvc.perform(post("/waitlist/" + entry + "/accept").session(two).with(csrf())).andReturn();
        assertThat(flash(accepted)).contains("Simulated offer accepted").contains("No hostel booking exists").doesNotContain("your reservation is confirmed");
    }

    @Test
    void ordinaryResourcesKeepTheirExactWordingLabelsAndBehaviour() throws Exception {
        seeder.seed();
        MockHttpSession one = login("student.one@thapar.demo.test");
        MockHttpSession two = login("student.two@thapar.demo.test");
        LocalDate date = weekday(4);

        // a library seat, a GD room, a lecture theatre and room, a CSED lab and an ELC room: book, read, list, cancel, as before
        for (String name : List.of("Seat G-01", "GD Room G-1", "LT101", "LP-101", "Programming Lab I (L007)", "ELC Project Room A (illustrative)")) {
            UUID id = resource(name);
            for (String url : new String[] { "/resources/" + id, "/resources/" + id + "/availability", "/resources/" + id + "/book", "/resources/" + id + "/calendar" }) {
                assertThat(page(one, url)).as(name + " " + url).doesNotContainIgnoringCase("simulated").doesNotContain("hostel office");
            }
            assertThat(page(one, "/resources/" + id + "/book")).contains("Confirm reservation").doesNotContain("Submit simulated request");
            assertThat(page(one, "/resources/" + id + "/calendar")).contains("Confirm booking").doesNotContain("data-simulated");
            MvcResult done = submit(one, id, date, "10:00", "11:00");
            assertThat(done.getResponse().getStatus()).as(name).isEqualTo(302);
            assertThat(flash(done)).isEqualTo("Your reservation is confirmed.");
            String detail = mvc.perform(get(done.getResponse().getRedirectedUrl()).session(one)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            assertThat(detail).contains(">CONFIRMED<").contains("Booked by").contains("Cancel this reservation").contains("Book again").doesNotContainIgnoringCase("simulated");
            // an occupied time is refused for another user
            assertThat(submit(two, id, date, "10:00", "11:00").getResponse().getStatus()).as(name + " conflict").isEqualTo(200);
        }
        assertThat(page(one, "/reservations?view=ALL")).contains(">CONFIRMED<").doesNotContainIgnoringCase("simulated");
        assertThat(count("select count(*) from reservations where status = 'CONFIRMED'")).isEqualTo(6);

        // cancellation keeps its wording
        UUID seatBooking = jdbc.queryForObject("select r.id from reservations r join resources x on x.id = r.resource_id where x.name = 'Seat G-01'", UUID.class);
        MvcResult cancel = mvc.perform(post("/reservations/" + seatBooking + "/cancel").session(one).with(csrf()).param("reason", "check")).andReturn();
        assertThat(flash(cancel)).isEqualTo("The reservation was cancelled and the time is available again.");

        // waitlist: FIFO on an occupied ordinary time, offer to the first waiter, notification without any simulation text
        UUID gd = resource("GD Room G-1");
        MockHttpSession three = login("student.three@thapar.demo.test");
        postAs(two, "/api/v1/resources/" + gd + "/waitlist", json("start", date + "T10:00", "end", date + "T11:00")).andExpect(status().isCreated());
        postAs(three, "/api/v1/resources/" + gd + "/waitlist", json("start", date + "T10:00", "end", date + "T11:00")).andExpect(status().isCreated());
        assertThat(jdbc.queryForList("select u.email from waitlist_entries w join users u on u.id = w.user_id where w.resource_id = ? order by w.created_at, w.id", String.class, gd))
                .containsExactly("student.two@thapar.demo.test", "student.three@thapar.demo.test");
        UUID gdBooking = jdbc.queryForObject("select id from reservations where resource_id = ? and status = 'CONFIRMED'", UUID.class, gd);
        postAs(one, "/api/v1/reservations/" + gdBooking + "/cancel", json("reason", "free it")).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("select u.email from waitlist_entries w join users u on u.id = w.user_id where w.resource_id = ? and w.status = 'OFFERED'", String.class, gd))
                .isEqualTo("student.two@thapar.demo.test");
        String message = jdbc.queryForObject("select message from notifications where type = 'WAITLIST_OFFER'", String.class);
        assertThat(message).contains("GD Room G-1").contains("Accept it to confirm the reservation.").doesNotContainIgnoringCase("simulated");
        UUID entry = jdbc.queryForObject("select id from waitlist_entries where status = 'OFFERED'", UUID.class);
        assertThat(page(two, "/waitlist/" + entry)).contains("Accept and confirm reservation").doesNotContainIgnoringCase("simulated");
        MvcResult accepted = mvc.perform(post("/waitlist/" + entry + "/accept").session(two).with(csrf())).andReturn();
        assertThat(flash(accepted)).isEqualTo("Offer accepted: your reservation is confirmed.");
    }

    @Test
    void theSimulationHelpersAreReadOnlyAndOnlyEverMatchGuestRooms() {
        seeder.seed();
        List<UUID> all = jdbc.queryForList("select id from resources", UUID.class);
        ResourceNotices notices = context.getBean(ResourceNotices.class);
        assertThat(notices.among(all)).hasSize(32);
        assertThat(notices.among(List.of())).isEmpty();
        assertThat(notices.isSimulatedResource(resource("Seat G-01"))).isFalse();
        assertThat(notices.isSimulatedResource(resource("Hostel K Guest Room 2 (illustrative)"))).isTrue();
        assertThat(notices.isSimulated("Library seat")).isFalse();
        assertThat(notices.forCategory("Library seat")).isEmpty();
        assertThat(com.slotwise.common.SimulatedFacility.suffixFor("CSED lab")).isEmpty();
    }

}
