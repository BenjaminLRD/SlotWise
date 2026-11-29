package com.slotwise.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

import com.slotwise.waitlist.WaitlistIntegrationTest;

/** The waitlist in the browser: join, offer, accept, decline, cancel, manager queue and notifications. */
class WaitlistWebFlowIT extends WaitlistIntegrationTest {

    private final String DATE = day(5).toString();

    private MvcResult submitJoin(org.springframework.mock.web.MockHttpSession session, String start, String end)
            throws Exception {
        return mvc.perform(post("/resources/" + resourceId + "/waitlist/join").session(session).with(csrf())
                .param("date", DATE).param("start", start).param("end", end)).andReturn();
    }

    @Test
    void theAvailabilityPageOffersToJoinTheWaitlistForReservedTimes() throws Exception {
        bookOk(alice, resourceId, at(5, "10:00"), at(5, "11:00"));

        mvc.perform(get("/resources/" + resourceId + "/availability?date=" + DATE).session(bob)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Join the waitlist")))
                .andExpect(content().string(containsString("/waitlist/join?date=" + DATE + "&amp;start=10:00&amp;end=11:00")));
    }

    @Test
    void theJoinFormIsPrefilledAndExplainsHowOffersWork() throws Exception {
        mvc.perform(get("/resources/" + resourceId + "/waitlist/join?date=" + DATE + "&start=10:00&end=11:00").session(bob))
                .andExpect(status().isOk()).andExpect(view().name("waitlist-join"))
                .andExpect(content().string(containsString("value=\"10:00")))
                .andExpect(content().string(containsString("not</strong> booked automatically")))
                .andExpect(content().string(containsString("10</span> minutes to accept")));
    }

    @Test
    void joiningFromTheFormCreatesAWaitingEntryShownInMyWaitlist() throws Exception {
        bookOk(alice, resourceId, at(5, "10:00"), at(5, "11:00"));

        MvcResult result = submitJoin(bob, "10:00", "11:00");

        assertThat(result.getResponse().getStatus()).isEqualTo(302);
        String location = result.getResponse().getRedirectedUrl();
        assertThat(location).startsWith("/waitlist/");
        mvc.perform(get(location).session(bob)).andExpect(status().isOk())
                .andExpect(content().string(containsString("WAITING")))
                .andExpect(content().string(containsString("Leave the waitlist")))
                .andExpect(content().string(containsString("Position")));
        mvc.perform(get("/waitlist").session(bob)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Lab"))).andExpect(content().string(containsString("WAITING")));
        mvc.perform(get("/waitlist").session(carol)).andExpect(content().string(containsString("Nothing here")));
    }

    @Test
    void joiningAFreeTimeShowsTheReasonAndALinkToBooking() throws Exception {
        MvcResult result = submitJoin(bob, "10:00", "11:00");

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        assertThat(result.getResponse().getContentAsString()).contains("Book it instead").contains("Go to booking");
        assertThat(count("select count(*) from waitlist_entries")).isZero();
    }

    @Test
    void joiningWithMissingFieldsReRendersTheFormWithoutCreatingAnything() throws Exception {
        mvc.perform(post("/resources/" + resourceId + "/waitlist/join").session(bob).with(csrf()).param("date", DATE))
                .andExpect(status().isOk()).andExpect(view().name("waitlist-join"))
                .andExpect(content().string(containsString("is-invalid")));
        assertThat(count("select count(*) from waitlist_entries")).isZero();
    }

    @Test
    void theOfferedUserSeesTheOfferAcceptsItAndLandsOnTheReservation() throws Exception {
        UUID[] ids = occupiedByAliceWithBobAndCarolWaiting(at(5, "10:00"), at(5, "11:00"));
        cancelReservation(alice, ids[0]).andExpect(status().isOk());

        mvc.perform(get("/notifications").session(bob)).andExpect(content().string(containsString("A time is offered to you")))
                .andExpect(content().string(containsString("/waitlist/" + ids[1])));
        mvc.perform(get("/dashboard").session(bob)).andExpect(content().string(containsString("sw-badge")));
        mvc.perform(get("/waitlist/" + ids[1]).session(bob)).andExpect(status().isOk())
                .andExpect(content().string(containsString("This time is being held for you")))
                .andExpect(content().string(containsString("Accept and confirm reservation")))
                .andExpect(content().string(containsString("Decline")))
                .andExpect(content().string(containsString("minutes left")));

        UUID hold = holdOf(ids[1]);
        mvc.perform(post("/waitlist/" + ids[1] + "/accept").session(bob).with(csrf()))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/reservations/" + hold))
                .andExpect(flash().attribute("success", containsString("confirmed")));
        mvc.perform(get("/reservations/" + hold).session(bob)).andExpect(content().string(containsString("CONFIRMED")));
        mvc.perform(get("/waitlist/" + ids[1]).session(bob)).andExpect(content().string(containsString("View your reservation")))
                .andExpect(content().string(containsString("you accepted the offer")));
        assertThat(entryStatus(ids[1])).isEqualTo("BOOKED");
    }

    @Test
    void decliningFromThePageHandsTheTimeOn() throws Exception {
        UUID[] ids = occupiedByAliceWithBobAndCarolWaiting(at(5, "10:00"), at(5, "11:00"));
        cancelReservation(alice, ids[0]).andExpect(status().isOk());

        mvc.perform(post("/waitlist/" + ids[1] + "/decline").session(bob).with(csrf()))
                .andExpect(redirectedUrl("/waitlist/" + ids[1])).andExpect(flash().attribute("success", containsString("declined")));
        assertThat(entryStatus(ids[1])).isEqualTo("CANCELLED");
        assertThat(entryStatus(ids[2])).isEqualTo("OFFERED");
        mvc.perform(get("/waitlist/" + ids[1]).session(bob)).andExpect(content().string(containsString("you declined the offer")));
        mvc.perform(get("/waitlist?view=HISTORY").session(bob)).andExpect(content().string(containsString("CANCELLED")));
    }

    @Test
    void leavingTheWaitlistFromThePage() throws Exception {
        UUID[] ids = occupiedByAliceWithBobAndCarolWaiting(at(5, "10:00"), at(5, "11:00"));

        mvc.perform(post("/waitlist/" + ids[2] + "/cancel").session(carol).with(csrf()))
                .andExpect(redirectedUrl("/waitlist/" + ids[2]))
                .andExpect(flash().attribute("success", containsString("left the waitlist")));
        assertThat(entryStatus(ids[2])).isEqualTo("CANCELLED");
    }

    @Test
    void anExpiredOfferShowsAClearErrorInsteadOfConfirming() throws Exception {
        UUID[] ids = occupiedByAliceWithBobAndCarolWaiting(at(5, "10:00"), at(5, "11:00"));
        cancelReservation(alice, ids[0]).andExpect(status().isOk());
        expireOffer(ids[1]);

        mvc.perform(get("/waitlist/" + ids[1]).session(bob)).andExpect(content().string(containsString("This offer has expired")))
                .andExpect(content().string(not(containsString("Accept and confirm reservation"))));
        mvc.perform(post("/waitlist/" + ids[1] + "/accept").session(bob).with(csrf()))
                .andExpect(redirectedUrl("/waitlist/" + ids[1])).andExpect(flash().attribute("error", containsString("expired")));
        assertThat(entryStatus(ids[1])).isEqualTo("EXPIRED");
    }

    @Test
    void thePagesRefuseAnotherUsersEntryAndNeedASession() throws Exception {
        UUID[] ids = occupiedByAliceWithBobAndCarolWaiting(at(5, "10:00"), at(5, "11:00"));

        mvc.perform(get("/waitlist/" + ids[1]).session(carol)).andExpect(status().isForbidden());
        mvc.perform(post("/waitlist/" + ids[1] + "/cancel").session(carol).with(csrf())).andExpect(status().isForbidden());
        mvc.perform(get("/waitlist")).andExpect(status().is3xxRedirection());
        mvc.perform(get("/notifications")).andExpect(status().is3xxRedirection());
        assertThat(entryStatus(ids[1])).isEqualTo("WAITING");
    }

    @Test
    void managersSeeTheQueueWithoutNamesAndOrdinaryMembersDoNotSeeTheTab() throws Exception {
        occupiedByAliceWithBobAndCarolWaiting(at(5, "10:00"), at(5, "11:00"));

        mvc.perform(get("/resources/" + resourceId + "/waitlist").session(admin)).andExpect(status().isOk())
                .andExpect(view().name("resource-waitlist"))
                .andExpect(content().string(containsString("WAITING")))
                .andExpect(content().string(containsString("managers do not see who is waiting")))
                .andExpect(content().string(not(containsString("bob@wl.test"))));
        mvc.perform(get("/resources/" + resourceId + "/availability").session(bob))
                .andExpect(content().string(not(containsString("/resources/" + resourceId + "/waitlist\""))));
    }

    @Test
    void notificationsCanBeMarkedReadFromThePage() throws Exception {
        UUID[] ids = occupiedByAliceWithBobAndCarolWaiting(at(5, "10:00"), at(5, "11:00"));
        cancelReservation(alice, ids[0]).andExpect(status().isOk());
        UUID notification = jdbc.queryForObject("select id from notifications where user_id = ?", UUID.class, bobId);

        mvc.perform(post("/notifications/" + notification + "/read").session(bob).with(csrf()))
                .andExpect(redirectedUrl("/notifications"));
        mvc.perform(post("/notifications/" + notification + "/read").session(carol).with(csrf()))
                .andExpect(flash().attributeExists("error")); // not hers: 404 shown as a message
        assertThat(count("select count(*) from notifications where user_id = ? and read_at is not null", bobId)).isEqualTo(1);
        mvc.perform(post("/notifications/read-all").session(carol).with(csrf())).andExpect(redirectedUrl("/notifications"));
        assertThat(count("select count(*) from notifications where user_id = ? and read_at is null", bobId)).isZero();
    }
}
