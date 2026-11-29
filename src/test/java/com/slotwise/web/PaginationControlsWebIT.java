package com.slotwise.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;

import com.slotwise.organization.Role;
import com.slotwise.reservation.ReservationIntegrationTest;

/**
 * First / Last pagination controls on the shared pager (resources listing: 12 per page) and the "Book a time" action
 * button. These are server-rendered pages, so the checks read the markup: which controls are links, which are disabled
 * (not focusable), where they point and which filters they keep.
 */
class PaginationControlsWebIT extends ReservationIntegrationTest {

    private UUID org;
    private MockHttpSession admin;

    @BeforeEach
    void fixtures() throws Exception {
        UUID alice = registerUser("alice@example.com");
        org = createOrganization(alice, "org-a");
        for (int i = 1; i <= 30; i++) { // 30 resources: three pages of 12, 12 and 6
            createResource(org, String.format("Room %02d", i));
        }
        admin = login("alice@example.com");
    }

    private String resources(String query) throws Exception {
        return mvc.perform(get("/organizations/" + org + "/resources" + query).session(admin)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    private static String pager(String html) {
        int start = html.indexOf("aria-label=\"Pages\"");
        assertThat(start).as("a pager is rendered").isPositive();
        return html.substring(start, html.indexOf("</nav>", start));
    }

    private static boolean linkTo(String pager, String label, String hrefContains) {
        Matcher m = Pattern.compile("<a [^>]*href=\"([^\"]*)\"[^>]*>" + label + "</a>").matcher(pager);
        return m.find() && m.group(1).contains(hrefContains);
    }

    private static boolean disabled(String pager, String label) {
        return Pattern.compile("<span [^>]*aria-disabled=\"true\"[^>]*>" + label + "</span>").matcher(pager).find()
                && !Pattern.compile("<a [^>]*>" + label + "</a>").matcher(pager).find();
    }

    @Test
    void onTheFirstPageFirstAndPreviousAreDisabledAndLastJumpsToThePageThree() throws Exception {
        String pager = pager(resources(""));
        assertThat(disabled(pager, "First")).isTrue();
        assertThat(disabled(pager, "Previous")).isTrue();
        assertThat(linkTo(pager, "Next", "page=1")).isTrue();
        assertThat(linkTo(pager, "Last", "page=2")).isTrue();
        assertThat(pager).contains("Page <span>1</span> of <span>3</span>").contains("aria-label=\"Last page\"");
    }

    @Test
    void onTheLastPageLastAndNextAreDisabledAndFirstJumpsBackToPageOne() throws Exception {
        String pager = pager(resources("?page=2"));
        assertThat(disabled(pager, "Last")).isTrue();
        assertThat(disabled(pager, "Next")).isTrue();
        assertThat(linkTo(pager, "First", "page=0")).isTrue();
        assertThat(linkTo(pager, "Previous", "page=1")).isTrue();
    }

    @Test
    void inTheMiddleEveryControlIsALink() throws Exception {
        String pager = pager(resources("?page=1"));
        assertThat(linkTo(pager, "First", "page=0")).isTrue();
        assertThat(linkTo(pager, "Previous", "page=0")).isTrue();
        assertThat(linkTo(pager, "Next", "page=2")).isTrue();
        assertThat(linkTo(pager, "Last", "page=2")).isTrue();
        assertThat(pager).doesNotContain("aria-disabled");
    }

    @Test
    void filtersAreKeptWhenJumpingToTheFirstOrLastPage() throws Exception {
        String pager = pager(resources("?minCapacity=1&page=1"));
        for (String[] control : new String[][] { { "First", "page=0\"" }, { "Last", "page=2\"" }, { "Next", "page=2\"" }, { "Previous", "page=0\"" } }) {
            Matcher m = Pattern.compile("<a [^>]*href=\"([^\"]*)\"[^>]*>" + control[0] + "</a>").matcher(pager);
            assertThat(m.find()).as(control[0]).isTrue();
            assertThat(m.group(1) + "\"").as(control[0] + " keeps the filter").contains("minCapacity=1&amp;").endsWith(control[1]);
        }
    }

    @Test
    void aSinglePageResultShowsTheCountButNoNavigationControls() throws Exception {
        UUID bobOrg = createOrganization(registerUser("bob@example.com"), "org-b");
        createResource(bobOrg, "Only room");
        MockHttpSession bob = login("bob@example.com");
        String html = mvc.perform(get("/organizations/" + bobOrg + "/resources").session(bob)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Showing 1–1 of 1 resources")))
                .andReturn().getResponse().getContentAsString();
        String pager = pager(html);
        assertThat(pager).doesNotContain("First").doesNotContain("Last").doesNotContain("Previous").doesNotContain("Next");
    }

    @Test
    void disabledControlsAreNotFocusableLinksAndEnabledOnesCarryAccessibleNames() throws Exception {
        String pager = pager(resources(""));
        // disabled: a span with aria-disabled and no href, so it is not a tab stop; enabled: a real link
        assertThat(pager).contains("<span class=\"btn btn-sm btn-outline-secondary disabled\" aria-disabled=\"true\" aria-label=\"First page\">First</span>");
        assertThat(pager).contains("aria-label=\"Last page\"").contains("rel=\"last\"").contains("rel=\"next\"");
    }

    // ---- the "Book a time" action -------------------------------------------------------------------------

    @Test
    void bookATimeIsAPrimaryButtonLinkingToTheSameBookingPage() throws Exception {
        UUID bobId = registerUser("bob@example.com");
        addMember(org, bobId, Role.USER);
        UUID lab = createResource(org, "Lab");
        openAllWeek(lab, "09:00", "18:00");
        MockHttpSession bob = login("bob@example.com");
        String html = mvc.perform(get("/resources/" + lab + "/availability?date=" + day(2)).session(bob)).andExpect(status().isOk())
                .andExpect(content().string(not(containsString("class=\"sw-link\">Book a time"))))
                .andReturn().getResponse().getContentAsString();
        Matcher m = Pattern.compile("<a class=\"btn btn-success sw-book-action\" role=\"button\" href=\"([^\"]+)\">Book a time</a>").matcher(html);
        assertThat(m.find()).as("Book a time is a button-styled link").isTrue();
        assertThat(m.group(1)).isEqualTo("/resources/" + lab + "/book?date=" + day(2));
        mvc.perform(get(m.group(1)).session(bob)).andExpect(status().isOk()); // same destination and permissions as before
    }
}
