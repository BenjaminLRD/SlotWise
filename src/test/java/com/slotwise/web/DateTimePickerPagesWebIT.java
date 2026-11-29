package com.slotwise.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;

import com.slotwise.organization.Role;
import com.slotwise.reservation.ReservationIntegrationTest;

/**
 * The date and time fields stay native inputs with their min, max, step and validation; every page loads the small script that
 * makes a click anywhere in the field open the browser's picker (behaviour itself: src/test/js/pickers.spec.html). The script is
 * served from this origin, so the Content-Security-Policy (script-src 'self') is not loosened.
 */
class DateTimePickerPagesWebIT extends ReservationIntegrationTest {

    private UUID lab;
    private MockHttpSession member;

    @BeforeEach
    void fixtures() throws Exception {
        UUID alice = registerUser("alice@example.com");
        UUID org = createOrganization(alice, "org-a");
        UUID bob = registerUser("bob@example.com");
        addMember(org, bob, Role.USER);
        lab = createResource(org, "Lab");
        openAllWeek(lab, "09:00", "18:00");
        member = login("bob@example.com");
    }

    @Test
    void everyPageWithDateOrTimeFieldsLoadsThePickerScriptAndKeepsNativeInputs() throws Exception {
        for (String url : new String[] { "/resources/" + lab + "/book?date=" + day(2), "/resources/" + lab + "/availability?date=" + day(2),
                "/resources/" + lab + "/calendar", "/resources/" + lab + "/waitlist/join?date=" + day(2) }) {
            String html = mvc.perform(get(url).session(member)).andExpect(status().isOk())
                    .andExpect(content().string(containsString("/js/pickers.js"))).andReturn().getResponse().getContentAsString();
            assertThat(html).as(url).containsAnyOf("type=\"date\"", "type=\"time\"").doesNotContain("flatpickr").doesNotContain("datepicker");
        }
        String form = mvc.perform(get("/resources/" + lab + "/book?date=" + day(2)).session(member)).andReturn().getResponse().getContentAsString();
        assertThat(form).contains("type=\"time\"").contains("step=\"").contains("required"); // step, required and validation stay with the browser
    }

    @Test
    void theScriptIsServedFromThisOriginAndTheContentSecurityPolicyStillForbidsInlineScripts() throws Exception {
        mvc.perform(get("/js/pickers.js")).andExpect(status().isOk()).andExpect(content().string(containsString("showPicker")));
        mvc.perform(get("/login")).andExpect(header().string("Content-Security-Policy", containsString("script-src 'self'")))
                .andExpect(header().string("Content-Security-Policy", org.hamcrest.Matchers.not(containsString("script-src 'self' 'unsafe-inline'"))));
        String css = mvc.perform(get("/css/slotwise.css")).andReturn().getResponse().getContentAsString();
        assertThat(css).contains("input[type=\"date\"], input[type=\"time\"] { cursor: pointer; }");
    }
}
