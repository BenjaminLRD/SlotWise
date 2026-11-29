package com.slotwise.showcase;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

import com.jayway.jsonpath.JsonPath;
import com.slotwise.campus.ThaparDemoSeeder;
import com.slotwise.reservation.ReservationIntegrationTest;

/**
 * The opt-in showcase generator against a real PostgreSQL database: real services, real rules, a fictional cast, FIFO queues,
 * a read-only preview, idempotency, isolation from existing data, and the restricted cleanup. The Thapar seeder is switched on only
 * to have the real resources (100 of them, 32 of which are simulated hostel guest rooms that must stay free of showcase slots).
 */
@TestPropertySource(properties = {
        "slotwise.campus.thapar-demo.enabled=true",
        "slotwise.campus.thapar-demo.password=correct-horse-battery",
        "slotwise.showcase.waitlist.enabled=true",
        "slotwise.showcase.waitlist.organizations=tiet-patiala,org-utc" })
class ShowcaseWaitlistGeneratorIT extends ReservationIntegrationTest {

    private static final Path CREDENTIALS = tempFile();
    private static final int BASE_USERS = 5;
    private static final int CAST = 14;

    private static Path tempFile() {
        try {
            Path path = Files.createTempFile("showcase-credentials", ".txt");
            Files.delete(path);
            return path;
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
    }

    @DynamicPropertySource
    static void showcase(DynamicPropertyRegistry registry) {
        registry.add("slotwise.showcase.waitlist.credentials-file", () -> CREDENTIALS.toString());
    }

    @Autowired
    ShowcaseWaitlistGenerator generator;
    @Autowired
    ThaparDemoSeeder thaparSeeder;
    @Autowired
    PasswordEncoder encoder;
    @Autowired
    org.springframework.transaction.support.TransactionTemplate tx;
    @Autowired
    com.slotwise.reservation.ReservationService reservationService;
    @Autowired
    com.slotwise.waitlist.WaitlistService waitlistService;

    private UUID utcOrg;

    @BeforeEach
    void fixtures() throws IOException {
        Files.deleteIfExists(CREDENTIALS);
        thaparSeeder.seed();
        UUID owner = registerUser("owner@example.com");
        utcOrg = createOrganization(owner, "org-utc");
        for (String name : List.of("Studio A", "Studio B")) {
            UUID id = createResource(utcOrg, name, "UTC");
            openAllWeek(id, "09:00", "17:00");
        }
        UUID real = registerUser("real.user@example.com");
        addMember(utcOrg, real, com.slotwise.organization.Role.USER);
    }

    private int count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    /** Hashes of every table, to prove a read-only command changed nothing. */
    private Map<String, String> everything() {
        Map<String, String> out = new java.util.TreeMap<>();
        for (String table : List.of("users", "organizations", "organization_members", "resources", "reservations", "waitlist_entries", "notifications")) {
            out.put(table, jdbc.queryForObject("select md5(coalesce(string_agg(t::text, '' order by t::text), '')) from " + table + " t", String.class));
        }
        return out;
    }

    /** A hash of all rows that are not showcase rows, to prove existing data is untouched. */
    private String untouched() {
        return String.join("|",
                jdbc.queryForObject("select md5(coalesce(string_agg(t::text, '' order by id), '')) from users t where email not like '%@waitlist.demo.test'", String.class),
                jdbc.queryForObject("select md5(coalesce(string_agg(t::text, '' order by id), '')) from organization_members t where user_id in (select id from users where email not like '%@waitlist.demo.test')", String.class),
                jdbc.queryForObject("select md5(coalesce(string_agg(t::text, '' order by id), '')) from reservations t where user_id in (select id from users where email not like '%@waitlist.demo.test')", String.class),
                jdbc.queryForObject("select md5(coalesce(string_agg(t::text, '' order by id), '')) from waitlist_entries t where user_id in (select id from users where email not like '%@waitlist.demo.test')", String.class));
    }

    private static final String SHOWCASE = "email like '%@waitlist.demo.test'";

    @Test
    void previewIsReadOnlyAndDescribesExactlyWhatGenerateThenDoes() {
        Map<String, String> before = everything();
        List<String> preview = generator.preview();
        assertThat(everything()).as("preview changes nothing").isEqualTo(before);
        assertThat(count("select count(*) from users where " + SHOWCASE)).isZero();
        String text = String.join("\n", preview);
        assertThat(text).contains("PREVIEW (read-only").contains("fictional users: " + (BASE_USERS + CAST) + " in total, " + (BASE_USERS + CAST) + " would be created")
                .contains("simulated hostel rooms left untouched (no slot, no queue): 32").contains("cast queues: 20 resources")
                .contains("Aarav Mehta").doesNotContainIgnoringCase("password");
        assertThat(count("select count(*) from waitlist_entries")).isZero();

        ShowcaseWaitlistGenerator.Result result = generator.generate();
        assertThat(result.castResources()).isEqualTo(20);
        assertThat(result.castEntriesCreated()).as("what the preview listed (3 to 5 people on each of 20 resources)").isBetween(60, 100);
        assertThat(generator.preview().toString()).contains("0 would be created").contains("cast waitlist entries that would be added: up to " + result.castEntriesCreated());
    }

    @Test
    void generationCreatesTheFictionalCastAndQueuesOnOrdinaryResourcesOnlyInFifoOrder() {
        String before = untouched();
        int resources = count("select count(*) from resources r join organizations o on o.id = r.organization_id where o.slug in ('tiet-patiala','org-utc')");
        assertThat(resources).isEqualTo(102);

        ShowcaseWaitlistGenerator.Result result = generator.generate();

        assertThat(result.usersCreated()).isEqualTo(BASE_USERS + CAST);
        assertThat(result.membershipsCreated()).isEqualTo((BASE_USERS + CAST) * 2); // two organizations
        assertThat(result.resourcesTargeted()).isEqualTo(102);
        assertThat(result.resourcesSkipped()).as("the 32 simulated hostel guest rooms get no showcase slot").isEqualTo(32);
        assertThat(result.resourcesPopulated()).isEqualTo(70);
        assertThat(result.holderReservationsCreated()).isEqualTo(70);
        assertThat(count("select count(*) from reservations r join resources x on x.id = r.resource_id where x.category = 'Hostel guest room'")).isZero();
        assertThat(count("select count(*) from waitlist_entries w join resources x on x.id = w.resource_id where x.category = 'Hostel guest room'")).isZero();

        assertThat(count("select count(distinct resource_id) from waitlist_entries")).isEqualTo(70);
        assertThat(count("select count(*) from waitlist_entries where status <> 'WAITING'")).as("nothing is offered or promoted").isZero();
        assertThat(count("select count(*) from notifications")).as("no notification is invented").isZero();
        assertThat(overlappingPairs()).isZero();
        assertThat(untouched()).as("existing users, memberships, reservations and entries unchanged").isEqualTo(before);

        // FIFO: the original waiters first in order 1, 2, 3 (4), then the cast; every entry is for the held slot; positions are 1..n
        List<Map<String, Object>> queues = jdbc.queryForList("""
                select w.resource_id,
                       string_agg(case when u.email like 'showcase.waitlist%' then substring(u.email from 'waitlist([0-9])') else 'c' end, '' order by w.created_at, w.id) as fifo,
                       count(distinct (w.starts_at, w.ends_at)) as intervals, count(*) as entries
                from waitlist_entries w join users u on u.id = w.user_id group by w.resource_id
                """);
        assertThat(queues).hasSize(70);
        int withCast = 0;
        for (Map<String, Object> q : queues) {
            assertThat((String) q.get("fifo")).matches("^(1234|123)c*$");
            assertThat(((Number) q.get("intervals")).intValue()).isEqualTo(1);
            if (((String) q.get("fifo")).contains("c")) {
                withCast++;
            }
        }
        assertThat(withCast).as("the cast is spread over 20 different resources").isEqualTo(20);
        assertThat(count("select count(distinct x.category) from waitlist_entries w join users u on u.id = w.user_id join resources x on x.id = w.resource_id where u.email like 'cast.%@waitlist.demo.test'"))
                .as("the cast queues are spread over several kinds of resource").isGreaterThanOrEqualTo(4);
        assertThat(count("""
                select count(*) from waitlist_entries w
                where not exists (select 1 from reservations r where r.resource_id = w.resource_id and r.status = 'CONFIRMED'
                                  and r.starts_at = w.starts_at and r.ends_at = w.ends_at)
                """)).as("each queue waits for a genuinely occupied time").isZero();
        assertThat(count("select count(*) from (select created_at, lag(created_at) over (partition by resource_id order by created_at, id) p from waitlist_entries) q where p is not null and created_at <= p"))
                .isZero();

        // the cast looks like people: varied names, one consistent fictional domain, nothing like User001
        List<String> names = jdbc.queryForList("select full_name from users where " + SHOWCASE + " and email like 'cast.%' order by full_name", String.class);
        assertThat(names).hasSize(CAST).doesNotHaveDuplicates().allSatisfy(n -> assertThat(n).matches("[A-Z][a-z]+ [A-Z][A-Za-z']+").doesNotContainPattern("\\d"));
        assertThat(jdbc.queryForList("select email from users where " + SHOWCASE, String.class)).allSatisfy(e -> assertThat(e).endsWith("@waitlist.demo.test"));
    }

    @Test
    void everySlotIsInTheFutureInsideTheScheduleOnTheGridAndInTheResourcesOwnZone() {
        generator.generate();
        List<Map<String, Object>> rows = jdbc.queryForList("""
                select distinct r.id, r.name, r.time_zone, w.starts_at, w.ends_at, p.slot_minutes, p.min_duration_minutes,
                       p.max_duration_minutes, p.min_notice_minutes, p.max_advance_days
                from waitlist_entries w join resources r on r.id = w.resource_id
                left join reservation_policies p on p.resource_id = r.id
                """);
        assertThat(rows).hasSize(70);
        Instant now = Instant.now();
        for (Map<String, Object> row : rows) {
            ZoneId zone = ZoneId.of((String) row.get("time_zone"));
            Instant start = ((Timestamp) row.get("starts_at")).toInstant();
            Instant end = ((Timestamp) row.get("ends_at")).toInstant();
            assertThat(start).isAfter(now);
            var from = start.atZone(zone);
            var to = end.atZone(zone);
            assertThat(from.toLocalDate()).as(row.get("name") + " stays within one local day").isEqualTo(to.toLocalDate());
            if (row.get("slot_minutes") != null) {
                int slot = ((Number) row.get("slot_minutes")).intValue();
                long minutes = java.time.Duration.between(start, end).toMinutes();
                assertThat((from.getHour() * 60 + from.getMinute()) % slot).as("grid of " + row.get("name")).isZero();
                assertThat(minutes % slot).isZero();
                assertThat(minutes).isBetween(((Number) row.get("min_duration_minutes")).longValue(), ((Number) row.get("max_duration_minutes")).longValue());
                assertThat(start).isAfterOrEqualTo(now.plusSeconds(60L * ((Number) row.get("min_notice_minutes")).longValue()));
                assertThat(start).isBeforeOrEqualTo(now.plusSeconds(86400L * ((Number) row.get("max_advance_days")).longValue()));
            }
            int isoDay = from.getDayOfWeek().getValue();
            int inside = count("""
                    select count(*) from resource_schedules s
                    where s.resource_id = ? and s.day_of_week = ? and s.opens_at <= ?::time and s.closes_at >= ?::time
                    """, row.get("id"), isoDay, from.toLocalTime().toString(), to.toLocalTime().toString());
            assertThat(inside).as("inside operating hours: " + row.get("name")).isEqualTo(1);
        }
    }

    @Test
    void aSecondRunCreatesNothingAndChangesNothing() throws IOException {
        generator.generate();
        int users = count("select count(*) from users");
        int reservationsBefore = count("select count(*) from reservations");
        int entries = count("select count(*) from waitlist_entries");
        int members = count("select count(*) from organization_members");
        String credentials = Files.readString(CREDENTIALS);
        String snapshot = jdbc.queryForObject("select md5(string_agg(t::text, '' order by id)) from waitlist_entries t", String.class);
        Map<String, String> all = everything();

        ShowcaseWaitlistGenerator.Result again = generator.generate();

        assertThat(again.usersCreated()).isZero();
        assertThat(again.membershipsCreated()).isZero();
        assertThat(again.holderReservationsCreated()).isZero();
        assertThat(again.holderReservationsReused()).isEqualTo(70);
        assertThat(again.entriesCreated()).isZero();
        assertThat(again.castEntriesCreated()).isZero();
        assertThat(again.castEntriesAlreadyPresent()).isPositive();
        assertThat(count("select count(*) from users")).isEqualTo(users);
        assertThat(count("select count(*) from reservations")).isEqualTo(reservationsBefore);
        assertThat(count("select count(*) from waitlist_entries")).isEqualTo(entries);
        assertThat(count("select count(*) from organization_members")).isEqualTo(members);
        assertThat(count("select count(*) from notifications")).isZero();
        assertThat(jdbc.queryForObject("select md5(string_agg(t::text, '' order by id)) from waitlist_entries t", String.class)).isEqualTo(snapshot);
        assertThat(everything()).isEqualTo(all);
        assertThat(Files.readString(CREDENTIALS)).as("the credentials file is not rewritten").isEqualTo(credentials);
    }

    @Test
    void credentialsAreRandomPerUserHashedInTheDatabaseAndKeptOnlyInTheRestrictedFile() throws IOException {
        generator.generate();
        List<String> lines = Files.readAllLines(CREDENTIALS, StandardCharsets.UTF_8).stream().filter(l -> !l.startsWith("#")).toList();
        assertThat(lines).hasSize(BASE_USERS + CAST);
        List<String> passwords = lines.stream().map(l -> l.substring(l.indexOf(',') + 1)).toList();
        assertThat(passwords).doesNotHaveDuplicates().allSatisfy(p -> assertThat(p).hasSize(24));
        for (String line : lines) {
            String email = line.substring(0, line.indexOf(','));
            String hash = jdbc.queryForObject("select password_hash from users where email = ?", String.class, email);
            assertThat(hash).doesNotContain(line.substring(line.indexOf(',') + 1));
            assertThat(encoder.matches(line.substring(line.indexOf(',') + 1), hash)).isTrue();
            assertThat(email).endsWith("@waitlist.demo.test");
        }
        assertThat(count("select count(*) from users where " + SHOWCASE + " and full_name like 'Showcase %'")).isEqualTo(BASE_USERS);
        assertThat(count("select count(*) from organization_members m join users u on u.id = m.user_id where u.email like '%@waitlist.demo.test' and m.role <> 'USER'")).isZero();
    }

    @Test
    void aRealMemberJoinsAndLeavesACastQueueAndTheQueueKeepsItsOrder() throws Exception {
        generator.generate();
        UUID resource = jdbc.queryForObject("""
                select w.resource_id from waitlist_entries w join users u on u.id = w.user_id
                where u.email like 'cast.%@waitlist.demo.test' limit 1
                """, UUID.class);
        Map<String, Object> slot = jdbc.queryForMap("select min(starts_at) s, min(ends_at) e from waitlist_entries where resource_id = ?", resource);
        String start = ((Timestamp) slot.get("s")).toInstant().toString();
        String end = ((Timestamp) slot.get("e")).toInstant().toString();
        List<String> order = jdbc.queryForList("select u.email from waitlist_entries w join users u on u.id = w.user_id where w.resource_id = ? order by w.created_at, w.id", String.class, resource);

        registerUser("student@example.com");
        UUID student = jdbc.queryForObject("select id from users where email = 'student@example.com'", UUID.class);
        UUID org = jdbc.queryForObject("select organization_id from resources where id = ?", UUID.class, resource);
        addMember(org, student, com.slotwise.organization.Role.USER);
        MockHttpSession session = login("student@example.com");

        String joined = postAs(session, "/api/v1/resources/" + resource + "/waitlist", json("start", start, "end", end)).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        assertThat((Integer) JsonPath.read(joined, "$.queuePosition")).as("a real member lands after everyone already waiting").isEqualTo(order.size() + 1);
        String id = JsonPath.read(joined, "$.id");
        assertThat(jdbc.queryForList("select u.email from waitlist_entries w join users u on u.id = w.user_id where w.resource_id = ? and w.status = 'WAITING' order by w.created_at, w.id", String.class, resource))
                .containsExactlyElementsOf(java.util.stream.Stream.concat(order.stream(), java.util.stream.Stream.of("student@example.com")).toList());
        String left = postAs(session, "/api/v1/waitlist/" + id + "/cancel", "{}").andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat((String) JsonPath.read(left, "$.status")).isEqualTo("CANCELLED");
        assertThat(jdbc.queryForList("select u.email from waitlist_entries w join users u on u.id = w.user_id where w.resource_id = ? and w.status = 'WAITING' order by w.created_at, w.id", String.class, resource))
                .as("the generated queue is exactly as before").containsExactlyElementsOf(order);
    }

    @Test
    void anAvailableSlotOffersTheTimeToTheFirstGeneratedWaiterByTheNormalEngine() throws Exception {
        generator.generate();
        UUID resource = jdbc.queryForObject("""
                select w.resource_id from waitlist_entries w join users u on u.id = w.user_id
                where u.email like 'showcase.waitlist1@%' limit 1
                """, UUID.class);
        String first = jdbc.queryForObject("select u.email from waitlist_entries w join users u on u.id = w.user_id where w.resource_id = ? order by w.created_at, w.id limit 1", String.class, resource);
        UUID holderReservation = jdbc.queryForObject("select id from reservations where resource_id = ? and status = 'CONFIRMED'", UUID.class, resource);
        // the administrator of the organization cancels the held slot: this is the "an available slot triggers an offer" step of a demonstration
        UUID org = jdbc.queryForObject("select organization_id from resources where id = ?", UUID.class, resource);
        UUID admin = registerUser("admin@example.com");
        addMember(org, admin, com.slotwise.organization.Role.ADMIN);
        postAs(login("admin@example.com"), "/api/v1/reservations/" + holderReservation + "/cancel", json("reason", "demo")).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("select u.email from waitlist_entries w join users u on u.id = w.user_id where w.resource_id = ? and w.status = 'OFFERED'", String.class, resource))
                .as("the first person in line is offered the time").isEqualTo(first);
        assertThat(count("select count(*) from waitlist_entries where resource_id = ? and status = 'WAITING'", resource)).isGreaterThanOrEqualTo(3);
        assertThat(count("select count(*) from notifications n join users u on u.id = n.user_id where u.email = ? and n.type = 'WAITLIST_OFFER'", first)).isEqualTo(1);
    }

    @Test
    void endedShowcaseSlotsAreRefreshedWithFreshQueuesWhileOldRecordsStayAndCancelledOnesAreLeftAlone() throws Exception {
        generator.generate();
        UUID refreshed = jdbc.queryForObject("""
                select w.resource_id from waitlist_entries w join users u on u.id = w.user_id
                where u.email like 'cast.%@waitlist.demo.test' limit 1
                """, UUID.class);
        UUID cancelled = jdbc.queryForObject("""
                select r.id from resources r where r.category = 'Library seat' and exists (select 1 from waitlist_entries w where w.resource_id = r.id)
                  and not exists (select 1 from waitlist_entries w join users u on u.id = w.user_id where w.resource_id = r.id and u.email like 'cast.%@waitlist.demo.test')
                limit 1
                """, UUID.class);
        // time passes: the held slot of one resource and its entries are now in the past
        jdbc.update("update reservations set starts_at = starts_at - interval '30 days', ends_at = ends_at - interval '30 days' where resource_id = ?", refreshed);
        jdbc.update("update waitlist_entries set starts_at = starts_at - interval '30 days', ends_at = ends_at - interval '30 days' where resource_id = ?", refreshed);
        int oldEntries = count("select count(*) from waitlist_entries where resource_id = ?", refreshed);
        // and someone cancels another resource's held slot while demonstrating an offer
        UUID org = jdbc.queryForObject("select organization_id from resources where id = ?", UUID.class, cancelled);
        UUID admin = registerUser("admin@example.com");
        addMember(org, admin, com.slotwise.organization.Role.ADMIN);
        UUID heldOther = jdbc.queryForObject("select id from reservations where resource_id = ? and status = 'CONFIRMED'", UUID.class, cancelled);
        postAs(login("admin@example.com"), "/api/v1/reservations/" + heldOther + "/cancel", json("reason", "demo")).andExpect(status().isOk());
        int reservationsOnCancelled = count("select count(*) from reservations where resource_id = ?", cancelled);
        int entriesOnCancelled = count("select count(*) from waitlist_entries where resource_id = ?", cancelled);

        ShowcaseWaitlistGenerator.Result result = generator.generate();

        assertThat(result.holderReservationsCreated()).as("one fresh slot for the resource whose slot ended").isEqualTo(1);
        assertThat(count("select count(*) from reservations where resource_id = ?", refreshed)).as("the old reservation stays as history").isEqualTo(2);
        assertThat(count("select count(*) from reservations where resource_id = ? and status = 'CONFIRMED' and ends_at > now()", refreshed)).isEqualTo(1);
        assertThat(overlappingPairs()).isZero();
        List<String> fresh = jdbc.queryForList("""
                select string_agg(case when u.email like 'showcase.waitlist%' then substring(u.email from 'waitlist([0-9])') else 'c' end, '' order by w.created_at, w.id)
                from waitlist_entries w join users u on u.id = w.user_id where w.resource_id = ? and w.starts_at > now() group by w.starts_at
                """, String.class, refreshed);
        assertThat(fresh).hasSize(1);
        assertThat(fresh.get(0)).as("a fresh FIFO queue on the new slot").matches("^(1234|123)c+$");
        assertThat(count("select count(*) from waitlist_entries where resource_id = ?", refreshed)).isGreaterThan(oldEntries);
        assertThat(count("select count(*) from reservations where resource_id = ?", cancelled)).as("a cancelled slot is left alone").isEqualTo(reservationsOnCancelled);
        assertThat(count("select count(*) from waitlist_entries where resource_id = ?", cancelled)).isEqualTo(entriesOnCancelled);
        assertThat(generator.generate().holderReservationsCreated()).as("and the refresh is idempotent").isZero();
    }

    private static final List<String> ORIGINAL_FIVE = List.of("showcase.booker@waitlist.demo.test", "showcase.waitlist1@waitlist.demo.test",
            "showcase.waitlist2@waitlist.demo.test", "showcase.waitlist3@waitlist.demo.test", "showcase.waitlist4@waitlist.demo.test");

    /** Everything the five original showcase accounts own, as one hash: accounts, memberships, reservations, entries, notifications. */
    private String originalFiveFingerprint() {
        String ids = "(select id from users where email in ('" + String.join("','", ORIGINAL_FIVE) + "'))";
        return String.join("|",
                jdbc.queryForObject("select md5(coalesce(string_agg(t::text, '' order by t::text), '')) from users t where id in " + ids, String.class),
                jdbc.queryForObject("select md5(coalesce(string_agg(t::text, '' order by t::text), '')) from organization_members t where user_id in " + ids, String.class),
                jdbc.queryForObject("select md5(coalesce(string_agg(t::text, '' order by t::text), '')) from reservations t where user_id in " + ids, String.class),
                jdbc.queryForObject("select md5(coalesce(string_agg(t::text, '' order by t::text), '')) from waitlist_entries t where user_id in " + ids, String.class),
                jdbc.queryForObject("select md5(coalesce(string_agg(t::text, '' order by t::text), '')) from notifications t where user_id in " + ids, String.class));
    }

    @Test
    void cleanupRemovesOnlyTheCastAndNeverTheFiveOriginalShowcaseAccountsOrLookAlikes() {
        generator.generate();                                               // creates the five originals AND the 14 cast accounts, as on the live demo
        // a real person who happens to use the same domain, and an impostor that merely LOOKS like a cast address
        UUID sameDomain = registerUser("someone.else@waitlist.demo.test");
        UUID impostor = registerUser("cast.aarav.mehta.fake@waitlist.demo.test");
        UUID wrongName = registerUser("cast.priya.nair@example.com");
        UUID org = jdbc.queryForObject("select id from organizations where slug = 'tiet-patiala'", UUID.class);
        addMember(org, sameDomain, com.slotwise.organization.Role.USER);
        addMember(org, impostor, com.slotwise.organization.Role.USER);
        assertThat(count("select count(*) from users where email like 'cast.%@waitlist.demo.test'")).isEqualTo(CAST + 1);   // 14 cast + the impostor
        assertThat(count("select count(*) from users where " + SHOWCASE)).isEqualTo(BASE_USERS + CAST + 2);

        String originalsBefore = originalFiveFingerprint();
        String othersBefore = untouched();
        int originalEntries = count("select count(*) from waitlist_entries w join users u on u.id = w.user_id where u.email in ('" + String.join("','", ORIGINAL_FIVE) + "')");
        int originalReservations = count("select count(*) from reservations r join users u on u.id = r.user_id where u.email in ('" + String.join("','", ORIGINAL_FIVE) + "')");
        int castEntries = count("select count(*) from waitlist_entries w join users u on u.id = w.user_id where u.email like 'cast.%@waitlist.demo.test' and u.id <> ?", impostor);
        assertThat(originalEntries).isPositive();
        assertThat(castEntries).isPositive();

        // the preview and inspect name exactly what cleanup would remove and what it protects
        String preview = String.join("\n", generator.preview());
        assertThat(preview).contains("cleanup scope: ONLY the " + CAST + " cast accounts").contains("would remove: cast.aarav.mehta@waitlist.demo.test (Aarav Mehta)")
                .contains("total: " + CAST + " accounts, " + castEntries + " entries").contains("PROTECTED (never removed): showcase.booker@waitlist.demo.test")
                .contains("PROTECTED (never removed): showcase.waitlist4@waitlist.demo.test").doesNotContain("cast.aarav.mehta.fake").doesNotContain("someone.else");
        assertThat(String.join("\n", generator.inspect())).contains("PROTECTED (never removed): showcase.waitlist1@waitlist.demo.test");

        assertThatThrownBy(() -> generator.cleanup("yes")).isInstanceOf(IllegalStateException.class);
        assertThat(count("select count(*) from users where email like 'cast.%@waitlist.demo.test'")).as("a refused cleanup removes nothing").isEqualTo(CAST + 1);

        ShowcaseWaitlistGenerator.CleanupResult gone = generator.cleanup(ShowcaseWaitlistGenerator.CLEANUP_CONFIRMATION);

        assertThat(gone.users()).isEqualTo(CAST);
        assertThat(gone.entries()).isEqualTo(castEntries);
        assertThat(gone.reservations()).isZero();                           // the cast holds no reservation; the booker's slots belong to an original account
        assertThat(count("select count(*) from users where email = 'cast.aarav.mehta@waitlist.demo.test'")).isZero();
        assertThat(count("select count(*) from users where email like 'cast.%@waitlist.demo.test'")).as("only the impostor look-alike is left of that namespace").isEqualTo(1);
        assertThat(jdbc.queryForObject("select email from users where email like 'cast.%@waitlist.demo.test'", String.class)).isEqualTo("cast.aarav.mehta.fake@waitlist.demo.test");
        // the five originals: all still there, every record byte-for-byte unchanged
        assertThat(count("select count(*) from users where email in ('" + String.join("','", ORIGINAL_FIVE) + "')")).isEqualTo(BASE_USERS);
        assertThat(originalFiveFingerprint()).as("the five original accounts and all their records are unchanged").isEqualTo(originalsBefore);
        assertThat(count("select count(*) from waitlist_entries w join users u on u.id = w.user_id where u.email in ('" + String.join("','", ORIGINAL_FIVE) + "')")).isEqualTo(originalEntries);
        assertThat(count("select count(*) from reservations r join users u on u.id = r.user_id where u.email in ('" + String.join("','", ORIGINAL_FIVE) + "')")).isEqualTo(originalReservations);
        // an account that only shares the domain, a look-alike, and the real users: untouched
        assertThat(count("select count(*) from users where email in ('someone.else@waitlist.demo.test', 'cast.aarav.mehta.fake@waitlist.demo.test', 'cast.priya.nair@example.com')")).isEqualTo(3);
        assertThat(untouched()).as("every record of every other user is unchanged").isEqualTo(othersBefore);
        assertThat(count("select count(*) from resources")).isEqualTo(102);
        assertThat(wrongName).isNotNull();

        // safe to repeat, and the generator still works afterwards (the cast is simply created again)
        ShowcaseWaitlistGenerator.CleanupResult again = generator.cleanup(ShowcaseWaitlistGenerator.CLEANUP_CONFIRMATION);
        assertThat(again.users()).isZero();
        assertThat(again.entries()).isZero();
        assertThat(originalFiveFingerprint()).isEqualTo(originalsBefore);
        assertThat(String.join("\n", generator.preview())).contains("eligible for cleanup now: no cast account exists");
    }

    @Test
    void aCastAddressWithTheWrongNameOrAnyOtherAccountOfTheDomainIsNeverOwned() {
        // the allow-list needs the exact e-mail AND the exact full name
        UUID twin = userService.register(new com.slotwise.identity.dto.RegisterRequest("Not Aarav", "cast.aarav.mehta@waitlist.demo.test", PASSWORD)).id();
        assertThat(generator.cleanupScope()).anyMatch(line -> line.contains("no cast account exists"));
        assertThat(generator.cleanup(ShowcaseWaitlistGeneratorIT.CLEANUP)).extracting(ShowcaseWaitlistGenerator.CleanupResult::users).isEqualTo(0);
        assertThat(count("select count(*) from users where id = ?", twin)).isEqualTo(1);
    }

    private static final String CLEANUP = ShowcaseWaitlistGenerator.CLEANUP_CONFIRMATION;

    @Test
    void inspectReportsWithoutSecretsAndTheCleanupScopeButCleanupNeedsExplicitConfirmation() {
        generator.generate();
        List<String> report = generator.inspect();
        assertThat(String.join("\n", report)).contains("showcase users: " + (BASE_USERS + CAST)).contains("resources with showcase entries: 70")
                .contains("waitlist1 > waitlist2 > waitlist3").contains("cleanup scope").doesNotContainIgnoringCase("password");
        assertThatThrownBy(() -> generator.cleanup("yes")).isInstanceOf(IllegalStateException.class);
        assertThat(count("select count(*) from users where " + SHOWCASE)).isEqualTo(BASE_USERS + CAST);
    }

    @Test
    void aProdProfileRefusesToGenerate() {
        var prod = new org.springframework.mock.env.MockEnvironment();
        prod.setActiveProfiles("prod");
        var guarded = new ShowcaseWaitlistGenerator(jdbc, tx, userRepository, organizationRepository, memberRepository,
                policyRepository, reservationService, waitlistService, encoder, prod, java.time.Clock.systemUTC(),
                "tiet-patiala", CREDENTIALS.toString(), 20);
        assertThatThrownBy(guarded::generate).isInstanceOf(IllegalStateException.class).hasMessageContaining("prod");
        assertThat(count("select count(*) from users where " + SHOWCASE)).isZero();
    }
}
