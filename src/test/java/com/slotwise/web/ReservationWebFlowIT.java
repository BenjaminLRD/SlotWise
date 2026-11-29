package com.slotwise.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MvcResult;

import com.slotwise.organization.Role;
import com.slotwise.reservation.ReservationIntegrationTest;

/** Booking workflows in the browser: forms, confirmation, history, cancellation and server-side permissions. */
class ReservationWebFlowIT extends ReservationIntegrationTest {

    private UUID alice, bob, carol, orgA, lab;
    private MockHttpSession aliceS, bobS, carolS;

    @BeforeEach
    void fixtures() throws Exception {
        alice = registerUser("alice@example.com");
        bob = registerUser("bob@example.com");
        carol = registerUser("carol@example.com");
        orgA = createOrganization(alice, "org-a");
        addMember(orgA, bob, Role.USER);
        addMember(orgA, carol, Role.USER);
        lab = createResource(orgA, "Computer Lab 1");
        openAllWeek(lab, "09:00", "18:00");
        aliceS = login("alice@example.com");
        bobS = login("bob@example.com");
        carolS = login("carol@example.com");
    }

    private MvcResult submit(MockHttpSession session, String date, String start, String end, String key) throws Exception {
        return mvc.perform(post("/resources/" + lab + "/book").session(session).with(csrf()).param("date", date)
                .param("start", start).param("end", end).param("idempotencyKey", key)).andReturn();
    }

    @Test
    void theBookingPageShowsFreeTimesRulesAndAForm() throws Exception {
        mvc.perform(get("/resources/" + lab + "/book?date=" + day(2)).session(bobS)).andExpect(status().isOk())
                .andExpect(view().name("reservation-book"))
                .andExpect(content().string(containsString("09:00 – 18:00")))
                .andExpect(content().string(containsString("Booking rules")))
                .andExpect(content().string(containsString("Confirm reservation")))
                .andExpect(content().string(containsString("name=\"idempotencyKey\"")))
                .andExpect(content().string(not(containsString("Reservations</a></li>")))); // no manager tab for ordinary users
    }

    @Test
    void aMemberBooksThroughTheFormSeesTheConfirmationAndTheHistory() throws Exception {
        MvcResult result = submit(bobS, day(2).toString(), "10:00", "11:00", "web-key-0001");

        assertThat(result.getResponse().getStatus()).isEqualTo(302);
        String location = result.getResponse().getRedirectedUrl();
        assertThat(location).startsWith("/reservations/");
        mvc.perform(get(location).session(bobS)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Computer Lab 1"))).andExpect(content().string(containsString("CONFIRMED")))
                .andExpect(content().string(containsString("Cancel reservation")));
        mvc.perform(get("/reservations").session(bobS)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Computer Lab 1")));
        mvc.perform(get("/reservations?view=CANCELLED").session(bobS)).andExpect(content().string(containsString("Nothing here yet")));
        mvc.perform(get("/resources/" + lab + "/book?date=" + day(2)).session(carolS))
                .andExpect(content().string(containsString("Already reserved"))).andExpect(content().string(containsString("10:00 – 11:00")));
    }

    @Test
    void doubleSubmittingTheSameFormDoesNotBookTwice() throws Exception {
        submit(bobS, day(2).toString(), "10:00", "11:00", "web-key-0002");
        MvcResult again = submit(bobS, day(2).toString(), "10:00", "11:00", "web-key-0002");

        assertThat(again.getResponse().getStatus()).isEqualTo(302);
        assertThat(jdbc.queryForObject("select count(*) from reservations", Integer.class)).isEqualTo(1);
    }

    @Test
    void conflictsAndRuleViolationsAreShownOnTheFormWithTheInputKept() throws Exception {
        submit(carolS, day(2).toString(), "10:00", "11:00", "web-key-0003");

        mvc.perform(post("/resources/" + lab + "/book").session(bobS).with(csrf()).param("date", day(2).toString())
                .param("start", "10:30").param("end", "11:30").param("idempotencyKey", "web-key-0004"))
                .andExpect(status().isOk()).andExpect(view().name("reservation-book"))
                .andExpect(content().string(containsString("no longer available")))
                .andExpect(content().string(containsString("10:30")));
        mvc.perform(post("/resources/" + lab + "/book").session(bobS).with(csrf()).param("date", day(2).toString())
                .param("start", "07:00").param("end", "08:00").param("idempotencyKey", "web-key-0005"))
                .andExpect(content().string(containsString("operating hours")));
        mvc.perform(post("/resources/" + lab + "/book").session(bobS).with(csrf()).param("date", day(2).toString())
                .param("start", "10:00").param("end", "10:10").param("idempotencyKey", "web-key-0006"))
                .andExpect(content().string(containsString("at least 30")));
        mvc.perform(post("/resources/" + lab + "/book").session(bobS).with(csrf()).param("date", "")
                .param("start", "").param("end", "").param("idempotencyKey", "web-key-0007"))
                .andExpect(status().isOk()).andExpect(content().string(containsString("is-invalid")));

        assertThat(jdbc.queryForObject("select count(*) from reservations", Integer.class)).isEqualTo(1);
    }

    @Test
    void theBookingFormRequiresACsrfTokenAndAnActiveMembership() throws Exception {
        mvc.perform(post("/resources/" + lab + "/book").session(bobS).param("date", day(2).toString()).param("start", "10:00")
                .param("end", "11:00").param("idempotencyKey", "web-key-0008")).andExpect(status().isForbidden());

        registerUser("mallory@example.com");
        MockHttpSession mallory = login("mallory@example.com");
        assertThat(submit(mallory, day(2).toString(), "10:00", "11:00", "web-key-0009").getResponse().getStatus()).isEqualTo(403);
        mvc.perform(get("/resources/" + lab + "/book").session(mallory)).andExpect(status().isForbidden());
        assertThat(jdbc.queryForObject("select count(*) from reservations", Integer.class)).isZero();
    }

    @Test
    void theOwnerCancelsFromTheDetailPageAndTheTimeIsReleased() throws Exception {
        UUID id = bookOk(bobS, lab, at(2, "10:00"), at(2, "11:00"));

        mvc.perform(post("/reservations/" + id + "/cancel").session(bobS).with(csrf()).param("reason", "Changed my mind"))
                .andExpect(status().is3xxRedirection()).andExpect(flash().attributeExists("success"));

        mvc.perform(get("/reservations/" + id).session(bobS)).andExpect(content().string(containsString("CANCELLED")))
                .andExpect(content().string(containsString("Changed my mind"))).andExpect(content().string(not(containsString("Cancel reservation"))));
        mvc.perform(get("/reservations?view=CANCELLED").session(bobS)).andExpect(content().string(containsString("Computer Lab 1")));
        assertThat(submit(carolS, day(2).toString(), "10:00", "11:00", "web-key-0010").getResponse().getStatus()).isEqualTo(302);
    }

    @Test
    void cancellationRuleViolationsAreShownAsMessages() throws Exception {
        UUID soon = insertConfirmed(orgA, lab, bob, java.time.Instant.now().plusSeconds(1800), java.time.Instant.now().plusSeconds(5400));

        mvc.perform(post("/reservations/" + soon + "/cancel").session(bobS).with(csrf())).andExpect(flash().attributeExists("error"));

        assertThat(reservationRepository.findById(soon).orElseThrow().isConfirmed()).isTrue();
    }

    @Test
    void otherUsersCannotSeeOrCancelAReservationThroughThePages() throws Exception {
        UUID id = bookOk(bobS, lab, at(2, "10:00"), at(2, "11:00"));

        mvc.perform(get("/reservations/" + id).session(carolS)).andExpect(status().isForbidden())
                .andExpect(content().string(not(containsString("Computer Lab 1"))));
        mvc.perform(post("/reservations/" + id + "/cancel").session(carolS).with(csrf())).andExpect(status().isForbidden());
        mvc.perform(get("/reservations/" + id).session(aliceS)).andExpect(status().isOk());   // administrator of the organization
        mvc.perform(get("/reservations/not-a-uuid").session(bobS)).andExpect(status().isBadRequest());
        assertThat(reservationRepository.findById(id).orElseThrow().isConfirmed()).isTrue();
    }

    @Test
    void managersAndAdministratorsHaveAReservationsPageForTheResourceUsersDoNot() throws Exception {
        bookOk(bobS, lab, at(2, "10:00"), at(2, "11:00"));

        mvc.perform(get("/resources/" + lab + "/reservations").session(aliceS)).andExpect(status().isOk())
                .andExpect(content().string(containsString("User bob@example.com")));   // the booker's display name
        mvc.perform(get("/resources/" + lab + "/reservations").session(bobS)).andExpect(status().isForbidden());
    }

    @Test
    void theAvailabilityPageShowsReservationsAndALinkToBook() throws Exception {
        bookOk(bobS, lab, at(2, "10:00"), at(2, "11:00"));

        mvc.perform(get("/resources/" + lab + "/availability?date=" + day(2)).session(carolS)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Reserved"))).andExpect(content().string(containsString("09:00 – 10:00")))
                .andExpect(content().string(containsString("11:00 – 18:00"))).andExpect(content().string(containsString("/book")));
    }

    @Test
    void theNavigationOffersTheReservationsPage() throws Exception {
        mvc.perform(get("/dashboard").session(bobS)).andExpect(content().string(containsString("href=\"/reservations\"")));
    }
}
