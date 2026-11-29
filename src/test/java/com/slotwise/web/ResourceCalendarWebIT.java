package com.slotwise.web;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;

import com.slotwise.organization.Role;
import com.slotwise.reservation.ReservationIntegrationTest;

/**
 * The calendar page is a shell: these tests cover what the server renders (page, tab, data the script needs, access
 * rules). The interactive behaviour (week navigation, slot selection, booking, conflict refresh, mobile layout) lives in
 * calendar.js and was verified in a real browser, because the project has no JavaScript test runner.
 */
class ResourceCalendarWebIT extends ReservationIntegrationTest {

    private UUID bob, orgA, lab;
    private MockHttpSession bobS;

    @BeforeEach
    void fixtures() throws Exception {
        UUID alice = registerUser("alice@example.com");
        bob = registerUser("bob@example.com");
        orgA = createOrganization(alice, "org-a");
        addMember(orgA, bob, Role.USER);
        lab = createResource(orgA, "Computer Lab 1");
        openAllWeek(lab, "09:00", "18:00");
        bobS = login("bob@example.com");
    }

    @Test
    void aMemberGetsTheCalendarShellWithEverythingTheScriptNeeds() throws Exception {
        mvc.perform(get("/resources/" + lab + "/calendar?date=2030-03-10").session(bobS)).andExpect(status().isOk())
                .andExpect(view().name("resource-calendar"))
                .andExpect(content().string(containsString("id=\"sw-cal\"")))
                .andExpect(content().string(containsString("data-calendar-url=\"/api/v1/resources/" + lab + "/calendar\"")))
                .andExpect(content().string(containsString("data-policy-url=\"/api/v1/resources/" + lab + "/reservation-policy\"")))
                .andExpect(content().string(containsString("data-book-url=\"/api/v1/reservations\"")))
                .andExpect(content().string(containsString("data-initial-date=\"2030-03-10\"")))
                .andExpect(content().string(containsString("data-csrf=\"")))
                .andExpect(content().string(containsString("data-csrf-header=\"")))
                .andExpect(content().string(containsString("/js/calendar.js")))
                .andExpect(content().string(containsString("Computer Lab 1")))
                .andExpect(content().string(containsString("Go to date")))
                .andExpect(content().string(containsString("Previous week")))
                .andExpect(content().string(containsString("Next week")))
                .andExpect(content().string(containsString("Use the classic form"))); // no-JavaScript and keyboard fallback
    }

    @Test
    void theCalendarIsATabForEveryoneAndTheOtherManagerTabsStayHidden() throws Exception {
        mvc.perform(get("/resources/" + lab + "/calendar").session(bobS))
                .andExpect(content().string(containsString("href=\"/resources/" + lab + "/calendar\"")))
                .andExpect(content().string(containsString("class=\"nav-link active\"")))
                .andExpect(content().string(not(containsString("Maintenance</a></li>"))));
        mvc.perform(get("/resources/" + lab).session(bobS))
                .andExpect(content().string(containsString("href=\"/resources/" + lab + "/calendar\"")));
    }

    @Test
    void anInvalidDateIsIgnoredInsteadOfFailing() throws Exception {
        for (String bad : new String[] { "not-a-date", "2030-02-31", "2030-13-01", "99999-01-01", "<script>" }) {
            mvc.perform(get("/resources/" + lab + "/calendar").param("date", bad).session(bobS)).andExpect(status().isOk())
                    .andExpect(content().string(not(containsString("data-initial-date="))))
                    .andExpect(content().string(not(containsString("<script>alert"))));
        }
    }

    @Test
    void theDatePathMayNotInjectMarkup() throws Exception {
        mvc.perform(get("/resources/" + lab + "/calendar").param("date", "\"><b>x</b>").session(bobS)).andExpect(status().isOk())
                .andExpect(content().string(not(containsString("<b>x</b>"))));
    }

    @Test
    void anonymousUsersAreSentToLogin() throws Exception {
        mvc.perform(get("/resources/" + lab + "/calendar")).andExpect(status().is3xxRedirection())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header().string("Location", containsString("/login")));
    }

    @Test
    void outsidersAndFormerMembersAreRefused() throws Exception {
        registerUser("mallory@example.com");
        MockHttpSession mallory = login("mallory@example.com");
        mvc.perform(get("/resources/" + lab + "/calendar").session(mallory)).andExpect(status().isForbidden());

        setMembership(orgA, bob, Role.USER, com.slotwise.organization.MembershipStatus.INACTIVE);
        mvc.perform(get("/resources/" + lab + "/calendar").session(bobS)).andExpect(status().isForbidden());
    }

    @Test
    void anUnknownResourceIsNotFound() throws Exception {
        mvc.perform(get("/resources/" + UUID.randomUUID() + "/calendar").session(bobS)).andExpect(status().is4xxClientError());
    }

    /**
     * calendar.js finds its parts through data-cal / data-cal-action hooks. If a hook is renamed in one place only the
     * calendar breaks silently, so the contract is checked here against the page the server really renders.
     */
    @Test
    void everyHookTheScriptUsesExistsInTheRenderedPage() throws Exception {
        String script;
        try (var in = getClass().getResourceAsStream("/static/js/calendar.js")) {
            script = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
        String html = mvc.perform(get("/resources/" + lab + "/calendar").session(bobS)).andReturn().getResponse().getContentAsString();

        var hooks = new java.util.TreeSet<String>();
        var matcher = java.util.regex.Pattern.compile("\\bq\\('([a-z-]+)'\\)").matcher(script);
        while (matcher.find()) {
            hooks.add(matcher.group(1));
        }
        org.assertj.core.api.Assertions.assertThat(hooks).as("hooks found in calendar.js").hasSizeGreaterThan(15);
        for (String hook : hooks) {
            org.assertj.core.api.Assertions.assertThat(html).as("data-cal=" + hook).contains("data-cal=\"" + hook + "\"");
        }
        var actions = new java.util.TreeSet<String>();
        var action = java.util.regex.Pattern.compile("action === '([a-z]+)'").matcher(script);
        while (action.find()) {
            actions.add(action.group(1));
        }
        org.assertj.core.api.Assertions.assertThat(actions).containsExactlyInAnyOrder("prev", "next", "today", "clear", "confirm");
        for (String name : actions) {
            org.assertj.core.api.Assertions.assertThat(html).as("data-cal-action=" + name).contains("data-cal-action=\"" + name + "\"");
        }
        for (String attribute : new String[] { "calendarUrl", "policyUrl", "bookUrl", "confirmUrl", "resourceId", "resourceName" }) {
            org.assertj.core.api.Assertions.assertThat(script).contains("root.dataset." + attribute);
        }
    }

    @Test
    void theConfirmationPageCongratulatesAfterABookingFromTheCalendar() throws Exception {
        UUID id = bookOk(bobS, lab, at(2, "10:00"), at(2, "11:00"));
        mvc.perform(get("/reservations/" + id + "?booked=1").session(bobS)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Your reservation is confirmed.")));
        mvc.perform(get("/reservations/" + id).session(bobS))
                .andExpect(content().string(not(containsString("Your reservation is confirmed."))));
    }
}
