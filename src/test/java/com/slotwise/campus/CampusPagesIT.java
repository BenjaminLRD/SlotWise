package com.slotwise.campus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.TimeZone;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import jakarta.persistence.EntityManagerFactory;

import org.hibernate.SessionFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.slotwise.resource.ResourceStatus;
import com.slotwise.reservation.ReservationIntegrationTest;

/** The campus facilities page, the interactive map's server-rendered contract, and the Indian-time display under three JVM zones. */
@ResourceLock(value = Resources.TIME_ZONE, mode = ResourceAccessMode.READ_WRITE)
class CampusPagesIT extends ReservationIntegrationTest {

    @Autowired
    PasswordEncoder encoder;
    @Autowired
    Environment environment;
    @Autowired
    EntityManagerFactory entityManagerFactory;

    private void seed() {
        new ThaparDemoSeeder(organizationRepository, memberRepository, userRepository, resourceRepository, scheduleRepository,
                policyRepository, assignmentRepository, encoder, environment, PASSWORD, "admin@demo.test").seed();
    }

    private UUID thapar() {
        return jdbc.queryForObject("select id from organizations where slug = 'tiet-patiala'", UUID.class);
    }

    private UUID resource(String name) {
        return jdbc.queryForObject("select id from resources where name = ?", UUID.class, name);
    }

    private String page(MockHttpSession session, String url) throws Exception {
        return mvc.perform(get(url).session(session)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    private static int occurrences(String text, String regex) {
        Matcher m = Pattern.compile(regex).matcher(text);
        int n = 0;
        while (m.find()) {
            n++;
        }
        return n;
    }

    @Test
    void theMapShowsBookablePlacesAndTheFourteenHostelLocationsAndListsTheirSpaces() throws Exception {
        seed();
        String html = page(login("student.one@thapar.demo.test"), "/organizations/" + thapar() + "/campus-map");

        for (String id : new String[] { "library", "lt", "lp-101", "lp-110", "csed", "hostel-i", "hostel-n" }) {
            assertThat(html).contains("data-hotspot=\"" + id + "\"").contains("aria-controls=\"panel-" + id + "\"")
                    .contains("id=\"panel-" + id + "\"");
        }
        assertThat(occurrences(html, "data-hotspot=\"")).as("markers: 7 bookable places + 14 location-only hostels").isEqualTo(21);
        assertThat(html).contains("Nava Nalanda Central Library: 55 bookable");      // 40 seats + 13 GD rooms + seminar hall + practice room
        // a building with several spaces lists them rather than being one resource
        assertThat(html).contains("GD Room 3-5").contains("Library Seminar Hall").contains("Seat F2-04").contains("LP-111")
                .contains("Programming Lab V (L208)").contains("Ira Hall Guest Room 1 (illustrative)");
        // a panel lists the lowest floor first (ground, then first, second, third)
        assertThat(html.indexOf("GD Room G-1")).isPositive().isLessThan(html.indexOf("GD Room 1-1"));
        assertThat(html.indexOf("GD Room 1-1")).isLessThan(html.indexOf("GD Room 2-1")).isLessThan(html.indexOf("GD Room 3-1"));
        // the ELC rooms have no place on the map, so no marker and no panel offers them
        assertThat(html).doesNotContain("ELC Project Room");
        // markers are real buttons with names; nothing about people or reservations reaches the map
        assertThat(html).contains("<button type=\"button\" class=\"sw-marker\"").contains("/js/campus-map.js")
                .doesNotContain("student.one").doesNotContain("@thapar.demo.test").doesNotContain("reservation_id");
        // the guest rooms carry their honesty notice in the panel
        assertThat(html).contains("Simulated request");
        // positions are percentages of the original 1200 x 652 image (library 886/1200, 366/652)
        assertThat(html).contains("left:73.83%;top:56.13%").contains("aspect-ratio:1200 / 652");
    }

    @Test
    void everyOneOfTheSixteenHostelsIsAWhiteMarkerWithItsNamePanelAndTwoGuestRoomsToRequest() throws Exception {
        seed();
        String html = page(login("student.one@thapar.demo.test"), "/organizations/" + thapar() + "/campus-map");
        String[][] hostels = { { "hostel-i", "Hostel I: Ira Hall", "Ira Hall Guest Room" }, { "hostel-n", "Hostel N: Ananta Hall", "Ananta Hall Guest Room" },
                { "hostel-k", "Hostel K: Ambaram Hall", "Hostel K Guest Room" }, { "hostel-l", "Hostel L: Viyat Hall", "Hostel L Guest Room" },
                { "hostel-m", "Hostel M: Anantam Hall", "Hostel M Guest Room" }, { "hostel-d", "Hostel D: Neeram Hall", "Hostel D Guest Room" },
                { "hostel-c", "Hostel C: Prithvi Hall", "Hostel C Guest Room" }, { "hostel-b", "Hostel B: Amritam Hall", "Hostel B Guest Room" },
                { "hostel-o", "Hostel O: Vyom Hall", "Hostel O Guest Room" }, { "hostel-j", "Hostel J: Tejas Hall", "Hostel J Guest Room" },
                { "hostel-e", "Hostel E", "Hostel E Guest Room" }, { "hostel-g", "Hostel G", "Hostel G Guest Room" },
                { "hostel-f", "Hostel F", "Hostel F Guest Room" }, { "hostel-fra", "Hostel FRA", "Hostel FRA Guest Room" },
                { "hostel-frg", "Hostel FRG", "Hostel FRG Guest Room" }, { "hostel-h", "Hostel H: Vyan Hall", "Hostel H Guest Room" } };
        assertThat(hostels.length).isEqualTo(16);
        for (String[] h : hostels) {
            assertThat(html).contains("data-hotspot=\"" + h[0] + "\"").contains("data-hotspot-pick=\"" + h[0] + "\"")
                    .contains("aria-label=\"" + h[1] + ": 2 bookable\"");
            int start = html.indexOf("id=\"panel-" + h[0] + "\"");
            assertThat(start).as(h[0] + " panel").isPositive();
            String panel = html.substring(start, html.indexOf("</section>", start));
            assertThat(panel).contains(">" + h[1] + "<").contains("Simulated request").contains("Request this room (simulated)")
                    .contains(h[2] + " 1 (illustrative)").contains(h[2] + " 2 (illustrative)");
            assertThat(occurrences(panel, "/availability")).as(h[0] + " links to its two rooms").isEqualTo(2);
            assertThat(panel).doesNotContain("Location only");
        }
        // one marker style only: no variant class and no orange rules remain
        assertThat(html).doesNotContain("is-location").doesNotContain("location only");
        assertThat(occurrences(html, "<button type=\"button\" class=\"sw-marker\"")).isEqualTo(21);
    }

    @Test
    void aPlaceDisappearsFromTheMapWhenItsResourcesAreNoLongerBookable() throws Exception {
        seed();
        MockHttpSession student = login("student.one@thapar.demo.test");
        jdbc.update("update resources set status = 'INACTIVE' where name in ('LP-110', 'LP-111')");

        String html = page(student, "/organizations/" + thapar() + "/campus-map");

        assertThat(html).doesNotContain("data-hotspot=\"lp-110\"").doesNotContain("LP-110").contains("data-hotspot=\"lp-101\"");
        assertThat(occurrences(html, "data-hotspot=\"")).isEqualTo(20);
    }

    @Test
    void organizationsWithoutAMapGetANotFoundAndNoMapLink() throws Exception {
        seed();
        UUID other = createOrganization(registerUser("owner@other.test"), "other-org");
        MockHttpSession owner = login("owner@other.test");

        mvc.perform(get("/organizations/" + other + "/campus-map").session(owner)).andExpect(status().isNotFound());
        mvc.perform(get("/organizations/" + other + "/campus").session(owner)).andExpect(status().isOk())
                .andExpect(content().string(not(containsString("Open the campus map"))));
        mvc.perform(get("/organizations/" + other).session(owner)).andExpect(content().string(not(containsString("/campus-map"))));
        mvc.perform(get("/organizations/" + thapar()).session(login("student.one@thapar.demo.test")))
                .andExpect(content().string(containsString("/campus-map"))).andExpect(content().string(containsString("Asia/Kolkata")));
    }

    @Test
    void theLibraryHasFourSeatingFloorsAndAFloorSelector() throws Exception {
        seed();
        MockHttpSession student = login("student.one@thapar.demo.test");
        String base = "/organizations/" + thapar() + "/campus";

        String ground = page(student, base);
        assertThat(ground).contains("Ground floor").contains("First floor").contains("Second floor").contains("Third floor")
                .doesNotContain("Fourth floor");
        assertThat(ground).contains(">G-01<").contains(">G-10<").doesNotContain(">F2-01<");
        assertThat(occurrences(ground, "class=\"sw-seat\"")).isEqualTo(10);               // one floor at a time
        assertThat(ground).contains("aria-current=\"page\"");

        String second = page(student, base + "?floor=Second floor");
        assertThat(second).contains(">F2-01<").contains(">F2-10<").doesNotContain(">G-01<");
        // an unknown floor falls back to the first one instead of failing
        assertThat(page(student, base + "?floor=Basement")).contains(">G-01<");
        // each seat links to its own calendar
        assertThat(second).contains("/resources/" + resource("Seat F2-01") + "/calendar");
        // the rooms in the library are listed once, with the demo-data label on the page
        assertThat(ground).contains("GD Room 2-3").contains("Library Seminar Hall").contains("illustrative");
    }

    @Test
    void theCategoryOverviewCountsWhatIsBookable() throws Exception {
        seed();
        String html = page(login("student.one@thapar.demo.test"), "/organizations/" + thapar() + "/campus");

        assertThat(html).contains("Library seat").contains("Library discussion room").contains("Seminar hall")
                .contains("Lecture room").contains("Lecture theatre").contains("CSED lab").contains("ELC space")
                .contains("Hostel guest room").contains("All times shown in Asia/Kolkata");
        assertThat(html).contains("/resources?category=Library%20seat");
    }

    // ---- Indian local times are the same whatever the server's own zone is ----------------------------------

    @ParameterizedTest
    @ValueSource(strings = { "Asia/Kolkata", "America/New_York", "UTC" })
    void indianTimesAndUtcLabelsDoNotDependOnTheJvmDefaultZone(String zone) throws Exception {
        seed();
        MockHttpSession student = login("student.one@thapar.demo.test");
        LocalDate date = LocalDate.now(ZoneId.of("Asia/Kolkata")).plusDays(2);
        while (date.getDayOfWeek() == DayOfWeek.SUNDAY) {
            date = date.plusDays(1);
        }
        UUID id = bookOk(student, resource("GD Room 2-1"), date + "T10:00", date + "T11:00");
        mvc.perform(post("/api/v1/reservations/" + id + "/cancel").session(student).with(csrf())
                .contentType("application/json").content("{}")).andExpect(status().isOk());
        // 00:15 UTC is 05:45 in Kolkata and 19:15 the previous day in New York
        Instant cancelledAt = Instant.parse("2026-11-24T00:15:00Z");
        jdbc.update("update reservations set cancelled_at = ? where id = ?", OffsetDateTime.ofInstant(cancelledAt, ZoneOffset.UTC), id);

        TimeZone original = TimeZone.getDefault();
        try {
            TimeZone.setDefault(TimeZone.getTimeZone(zone));
            String html = page(student, "/reservations/" + id);
            assertThat(html).contains(date + " 10:00 (Asia/Kolkata)").contains("2026-11-24 00:15 (UTC)")
                    .doesNotContain("2026-11-24 05:45").doesNotContain("2026-11-23 19:15");
            assertThat(page(student, "/resources/" + resource("GD Room 2-1") + "/availability?date=" + date))
                    .contains("Asia/Kolkata").contains("08:00 – 20:00");
        } finally {
            TimeZone.setDefault(original);
        }
    }

    @Test
    void campusSeatsAreOrdinaryResourcesSoTheNormalResourceListFiltersWork() throws Exception {
        seed();
        MockHttpSession student = login("student.one@thapar.demo.test");

        String html = page(student, "/organizations/" + thapar() + "/resources?category=Library seat&location=Second floor");

        assertThat(html).contains("Seat F2-01").doesNotContain("Seat G-01").doesNotContain("GD Room");
        assertThat(resourceStatusOf("Seat F2-01")).isEqualTo(ResourceStatus.ACTIVE.name());
    }

    private String resourceStatusOf(String name) {
        return jdbc.queryForObject("select status from resources where name = ?", String.class, name);
    }

    @Test
    void theCampusPagesUseAFixedNumberOfQueriesWhateverTheSizeOfTheCatalogue() throws Exception {
        seed();
        MockHttpSession student = login("student.one@thapar.demo.test");
        org.hibernate.stat.Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        statistics.setStatisticsEnabled(true);
        String base = "/organizations/" + thapar();
        try {
            page(student, base + "/campus-map"); // warm-up: first use of caches and templates
            long small = statementsFor(student, base);
            for (int i = 0; i < 150; i++) {
                createResource(thapar(), "Extra room " + i, "Asia/Kolkata");
            }
            long large = statementsFor(student, base);

            assertThat(large).as("statements with 222 resources equal statements with 72: no per-resource queries").isEqualTo(small);
            assertThat(small).as("statements for the overview, library and map pages together").isLessThanOrEqualTo(40);
        } finally {
            statistics.setStatisticsEnabled(false);
        }
    }

    private long statementsFor(MockHttpSession session, String base) throws Exception {
        org.hibernate.stat.Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        statistics.clear();
        page(session, base + "/campus");
        page(session, base + "/campus?floor=Third floor");
        page(session, base + "/campus-map");
        return statistics.getPrepareStatementCount();
    }
}
