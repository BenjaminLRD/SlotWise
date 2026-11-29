package com.slotwise.showcase;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import com.slotwise.common.SimulatedFacility;
import com.slotwise.common.exception.BusinessRuleException;
import com.slotwise.common.exception.ConflictException;
import com.slotwise.identity.AccountUserDetails;
import com.slotwise.identity.User;
import com.slotwise.identity.UserRepository;
import com.slotwise.organization.OrganizationMember;
import com.slotwise.organization.OrganizationMemberRepository;
import com.slotwise.organization.OrganizationRepository;
import com.slotwise.organization.Role;
import com.slotwise.reservation.ReservationPolicy;
import com.slotwise.reservation.ReservationPolicy.Rules;
import com.slotwise.reservation.ReservationPolicyRepository;
import com.slotwise.reservation.ReservationService;
import com.slotwise.reservation.dto.BookReservationRequest;
import com.slotwise.waitlist.WaitlistService;
import com.slotwise.waitlist.dto.JoinWaitlistRequest;

/**
 * Showcase-only waitlist activity for demonstrations. <b>Explicitly opt-in</b>: the bean exists only when
 * {@code slotwise.showcase.waitlist.enabled=true}; nothing in normal start-up, the Thapar seeder or any profile creates it.
 *
 * <p>Everything goes through the real services, as the signed-in showcase user, so every business rule applies (organization
 * membership, opening hours, slot grid, notice and advance limits, duration, overlap protection, FIFO ordering). A waitlist
 * can only be joined for a time that is genuinely occupied, so for each resource one clearly named showcase "booker" holds
 * one isolated future slot (a normal reservation, made through the booking service); a few showcase waiters then join the
 * queue for exactly that time, in order. Nothing is offered, accepted, promoted or cancelled here.
 *
 * <p>Ownership: the five original showcase accounts ({@code showcase.booker}, {@code showcase.waitlist1..4}) and the 14 fictional cast
 * accounts ({@code cast.<first>.<last>}) share the domain {@value #DOMAIN}, but only the CAST is owned by {@link #cleanup}, which matches
 * the exact cast e-mail AND name, never the domain. The generator never changes an existing user, membership, reservation or entry, and a
 * repeat run finds what it made and adds nothing. {@link #cleanup} removes only records owned by the cast accounts and only on request.
 */
@Component
@ConditionalOnProperty(prefix = "slotwise.showcase.waitlist", name = "enabled", havingValue = "true")
public class ShowcaseWaitlistGenerator {

    private static final Logger log = LoggerFactory.getLogger(ShowcaseWaitlistGenerator.class);

    public static final String DOMAIN = "@waitlist.demo.test";
    public static final String BOOKER_EMAIL = "showcase.booker" + DOMAIN;
    public static final int WAITERS = 4;

    /**
     * Ownership of the cast: a cast account is exactly one of the {@link #CAST} entries, i.e. its e-mail is {@code cast.<first>.<last>} in
     * {@value #DOMAIN} AND its full name is the cast member's name. The five original showcase accounts ({@code showcase.booker} and
     * {@code showcase.waitlist1} to {@code 4}) share the domain but are NOT owned by cast cleanup, and neither is any other account that merely
     * has the same domain or a look-alike address.
     */
    public static final String CAST_PREFIX = "cast.";

    /**
     * The fictional cast: varied, natural-looking people who appear in the queues so they read like real ones. Every address is in
     * {@value #DOMAIN} and every name is invented; none corresponds to a real account. The list is fixed (not random at run time),
     * so a repeat run finds the same people and a preview shows exactly what generation will do.
     */
    public record Person(String first, String last) {
        public String name() {
            return first + " " + last;
        }

        /** {@code cast.<first>.<last>@waitlist.demo.test}: the {@value #CAST_PREFIX} prefix is the ownership namespace of this generator. */
        public String email() {
            return CAST_PREFIX + (first + "." + last).toLowerCase().replaceAll("[^a-z.]", "") + DOMAIN;
        }
    }

    static final List<Person> CAST = List.of(new Person("Aarav", "Mehta"), new Person("Diya", "Kapoor"), new Person("Kabir", "Sandhu"),
            new Person("Meera", "Iyer"), new Person("Rohan", "Bhatia"), new Person("Ananya", "Rao"), new Person("Ishaan", "Gill"),
            new Person("Naina", "Verma"), new Person("Tanvir", "Hossain"), new Person("Sofia", "Marini"), new Person("Liam", "O'Connor"),
            new Person("Priya", "Nair"), new Person("Zoya", "Qureshi"), new Person("Arjun", "Malhotra"));
    public static final String CLEANUP_CONFIRMATION = "DELETE-SHOWCASE-DATA";

    /** What one generate run did. */
    public record Result(int usersCreated, int membershipsCreated, int resourcesTargeted, int resourcesPopulated,
            int holderReservationsCreated, int holderReservationsReused, int entriesCreated, int entriesAlreadyPresent,
            int resourcesSkipped, int castResources, int castEntriesCreated, int castEntriesAlreadyPresent) {
    }

    public record CleanupResult(int entries, int reservations, int users) {
    }

    private record Target(UUID id, UUID organizationId, String name, String zone, String category) {
    }

    private record Slot(Instant start, Instant end) {
    }

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final UserRepository users;
    private final OrganizationRepository organizations;
    private final OrganizationMemberRepository members;
    private final ReservationPolicyRepository policies;
    private final ReservationService reservations;
    private final WaitlistService waitlist;
    private final PasswordEncoder passwordEncoder;
    private final Environment environment;
    private final Clock clock;
    private final String organizationSlugs;
    private final String credentialsFile;
    private final int castResources;
    private final SecureRandom random = new SecureRandom();

    ShowcaseWaitlistGenerator(JdbcTemplate jdbc, TransactionTemplate tx, UserRepository users,
            OrganizationRepository organizations, OrganizationMemberRepository members,
            ReservationPolicyRepository policies, ReservationService reservations, WaitlistService waitlist,
            PasswordEncoder passwordEncoder, Environment environment, Clock clock,
            @Value("${slotwise.showcase.waitlist.organizations:tiet-patiala,demo-university,engineering-faculty}") String organizationSlugs,
            @Value("${slotwise.showcase.waitlist.credentials-file:}") String credentialsFile,
            @Value("${slotwise.showcase.waitlist.cast-resources:20}") int castResources) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.users = users;
        this.organizations = organizations;
        this.members = members;
        this.policies = policies;
        this.reservations = reservations;
        this.waitlist = waitlist;
        this.passwordEncoder = passwordEncoder;
        this.environment = environment;
        this.clock = clock;
        this.organizationSlugs = organizationSlugs;
        this.credentialsFile = credentialsFile;
        this.castResources = Math.max(0, castResources);
    }

    // ---- generate -----------------------------------------------------------------------------------------------

    public Result generate() {
        if (environment.acceptsProfiles(Profiles.of("prod"))) {
            throw new IllegalStateException("The showcase waitlist data must not be generated under the prod profile.");
        }
        List<Target> targets = targets();
        int[] n = new int[6]; // users, memberships, holder created, holder reused, entries created, entries present
        int populated = 0;
        int skipped = 0;

        Map<String, UUID> people = ensureUsers(n);
        for (UUID organizationId : targets.stream().map(Target::organizationId).distinct().toList()) {
            for (UUID userId : people.values()) {
                ensureMembership(organizationId, userId, n);
            }
        }

        UUID booker = people.get(BOOKER_EMAIL);
        List<UUID> waiters = new ArrayList<>();
        for (int i = 1; i <= WAITERS; i++) {
            waiters.add(people.get(waiterEmail(i)));
        }
        int index = 0;
        Map<UUID, Slot> slots = new HashMap<>();
        for (Target target : targets) {
            Slot slot = holderSlot(target, booker, index, n);
            if (slot == null) {
                skipped++;
                log.warn("Showcase waitlist: no showcase slot for one resource (none could be booked, or it is a simulated facility without one); it was skipped.");
                index++;
                continue;
            }
            slots.put(target.id(), slot);
            int count = index % 2 == 0 ? WAITERS : WAITERS - 1; // 4 waiters on every other resource, otherwise 3
            for (int i = 0; i < count; i++) {
                joinOnce(target, waiters.get(i), slot, n);
            }
            populated++;
            index++;
        }
        // the fictional cast joins the queues AFTER the waiters that are already there (FIFO is kept by the waitlist service itself)
        int[] c = new int[6]; // same layout as n: [4] entries created, [5] already present
        Map<Target, List<Person>> plan = castPlan(targets.stream().filter(t -> slots.containsKey(t.id())).toList());
        for (var entry : plan.entrySet()) {
            for (Person person : entry.getValue()) {
                joinOnce(entry.getKey(), people.get(person.email()), slots.get(entry.getKey().id()), c);
            }
        }
        Result result = new Result(n[0], n[1], targets.size(), populated, n[2], n[3], n[4], n[5], skipped, plan.size(), c[4], c[5]);
        log.info("Showcase waitlist data: {}", result);
        return result;
    }

    private static String waiterEmail(int i) {
        return "showcase.waitlist" + i + DOMAIN;
    }

    private static String waiterName(int i) {
        return "Showcase Waitlist " + i;
    }

    private List<Target> targets() {
        List<String> slugs = List.of(organizationSlugs.split(",")).stream().map(String::strip).filter(s -> !s.isEmpty()).toList();
        List<Target> found = new ArrayList<>();
        for (String slug : slugs) {
            found.addAll(jdbc.query("""
                    select r.id, r.organization_id, r.name, r.time_zone, r.category
                    from resources r join organizations o on o.id = r.organization_id
                    where o.slug = ? and r.status = 'ACTIVE' and o.status = 'ACTIVE'
                    order by lower(r.name), r.id
                    """, (rs, i) -> new Target(rs.getObject("id", UUID.class), rs.getObject("organization_id", UUID.class),
                    rs.getString("name"), rs.getString("time_zone"), rs.getString("category")), slug));
        }
        return found;
    }

    // ---- people ---------------------------------------------------------------------------------------------------

    private Map<String, UUID> ensureUsers(int[] n) {
        Map<String, String> known = readCredentials();
        Map<String, String> wanted = new LinkedHashMap<>();
        wanted.put(BOOKER_EMAIL, "Showcase Booker");
        for (int i = 1; i <= WAITERS; i++) {
            wanted.put(waiterEmail(i), waiterName(i));
        }
        for (Person person : CAST) {
            wanted.put(person.email(), person.name());
        }
        Map<String, UUID> ids = new HashMap<>();
        List<String[]> toCreate = new ArrayList<>();
        for (var entry : wanted.entrySet()) {
            var existing = users.findByEmail(entry.getKey());
            if (existing.isPresent()) {
                ids.put(entry.getKey(), existing.get().getId());
            } else {
                toCreate.add(new String[] { entry.getKey(), entry.getValue(), known.getOrDefault(entry.getKey(), newPassword()) });
            }
        }
        if (!toCreate.isEmpty()) {
            // The secret goes to the restricted file first, so a user can never exist without a recorded password.
            appendCredentials(toCreate.stream().filter(c -> !known.containsKey(c[0])).toList());
            for (String[] c : toCreate) {
                User user = users.saveAndFlush(new User(c[0], c[1], passwordEncoder.encode(c[2])));
                ids.put(c[0], user.getId());
                n[0]++;
            }
        }
        return ids;
    }

    private String newPassword() {
        byte[] bytes = new byte[18];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes); // 24 characters
    }

    private Map<String, String> readCredentials() {
        Map<String, String> found = new HashMap<>();
        if (credentialsFile.isBlank() || !Files.exists(Path.of(credentialsFile))) {
            return found;
        }
        try {
            for (String line : Files.readAllLines(Path.of(credentialsFile), StandardCharsets.UTF_8)) {
                int comma = line.indexOf(',');
                if (!line.startsWith("#") && comma > 0) {
                    found.put(line.substring(0, comma).strip(), line.substring(comma + 1).strip());
                }
            }
        } catch (IOException ex) {
            throw new IllegalStateException("The credentials file could not be read.", ex);
        }
        return found;
    }

    private void appendCredentials(List<String[]> created) {
        if (created.isEmpty()) {
            return;
        }
        if (credentialsFile.isBlank()) {
            throw new IllegalStateException(
                    "slotwise.showcase.waitlist.credentials-file is required to create showcase users (passwords are never printed).");
        }
        StringBuilder text = new StringBuilder();
        Path path = Path.of(credentialsFile);
        if (!Files.exists(path) || path.toFile().length() == 0) {
            text.append("# Showcase waitlist users: email,password (restricted file; never commit or share)\n");
        }
        created.forEach(c -> text.append(c[0]).append(',').append(c[2]).append('\n'));
        try {
            Files.writeString(path, text, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException ex) {
            throw new IllegalStateException("The credentials file could not be written.", ex);
        }
    }

    private void ensureMembership(UUID organizationId, UUID userId, int[] n) {
        if (members.existsByOrganizationIdAndUserId(organizationId, userId)) {
            return;
        }
        tx.executeWithoutResult(status -> {
            var organization = organizations.findById(organizationId).orElseThrow();
            members.saveAndFlush(new OrganizationMember(organization, users.findById(userId).orElseThrow(), Role.USER));
        });
        n[1]++;
    }

    // ---- the cast's queues: which resources, which people -------------------------------------------------------------

    /**
     * Picks up to {@code cast-resources} resources spread across organizations and categories (round robin over the groups, names in
     * order) and, for each, three to five cast members in a fixed, varied order. Simulated facilities (hostel guest rooms) are never
     * chosen. Pure function of the targets, so a preview and a real run agree.
     */
    Map<Target, List<Person>> castPlan(List<Target> candidates) {
        Map<String, List<Target>> groups = new java.util.TreeMap<>();
        candidates.stream().filter(t -> !SimulatedFacility.isSimulated(t.category()))
                .sorted(java.util.Comparator.comparing((Target t) -> t.name().toLowerCase()).thenComparing(Target::id))
                .forEach(t -> groups.computeIfAbsent(t.organizationId() + "|" + t.category().toLowerCase(), k -> new ArrayList<>()).add(t));
        Map<Target, List<Person>> plan = new LinkedHashMap<>();
        for (int round = 0; plan.size() < castResources; round++) {
            boolean any = false;
            for (List<Target> group : groups.values()) {
                if (round < group.size() && plan.size() < castResources) {
                    any = true;
                    Target t = group.get(round);
                    long h = t.id().getLeastSignificantBits() ^ t.id().getMostSignificantBits();
                    int start = (int) Math.floorMod(h, (long) CAST.size());
                    int size = 3 + (int) Math.floorMod(h >>> 8, 3L);   // three to five people
                    List<Person> chosen = new ArrayList<>();
                    for (int k = 0; k < size; k++) {
                        chosen.add(CAST.get((start + k * 3) % CAST.size())); // step 3 never repeats within 14 people
                    }
                    plan.put(t, chosen);
                }
            }
            if (!any) {
                break;
            }
        }
        return plan;
    }

    /** What {@link #generate()} would do, computed read-only: nothing is written, booked, joined or created. */
    public List<String> preview() {
        List<String> out = new ArrayList<>();
        List<Target> targets = targets();
        Map<String, String> wanted = new LinkedHashMap<>();
        wanted.put(BOOKER_EMAIL, "Showcase Booker");
        for (int i = 1; i <= WAITERS; i++) {
            wanted.put(waiterEmail(i), waiterName(i));
        }
        CAST.forEach(person -> wanted.put(person.email(), person.name()));
        long missing = wanted.keySet().stream().filter(email -> users.findByEmail(email).isEmpty()).count();
        out.add("PREVIEW (read-only: nothing below has been created)");
        out.add("fictional users: " + wanted.size() + " in total, " + missing + " would be created, " + (wanted.size() - missing) + " already exist");
        out.add("  every address ends in " + DOMAIN + "; cast: " + CAST.stream().map(Person::name).collect(java.util.stream.Collectors.joining(", ")));
        out.add("target resources (active, in: " + organizationSlugs + "): " + targets.size());
        UUID booker = users.findByEmail(BOOKER_EMAIL).map(User::getId).orElse(null);
        int reused = 0;
        int fresh = 0;
        int refreshed = 0;
        int leftAlone = 0;
        int simulatedLeft = 0;
        List<Target> candidates = new ArrayList<>();
        for (Target t : targets) {
            Holder state = holderState(t, booker);
            if ("CANCELLED".equals(state.kind())) {
                leftAlone++;
            } else if ("ACTIVE".equals(state.kind())) {
                reused++;
                candidates.add(t);
            } else if (SimulatedFacility.isSimulated(t.category())) {
                simulatedLeft++;
            } else {
                if ("ENDED".equals(state.kind())) {
                    refreshed++;
                } else {
                    fresh++;
                }
                candidates.add(t);
            }
        }
        out.add("showcase slots: " + reused + " still ahead (reused); " + refreshed + " ended (a fresh slot would be booked through the booking service, the old one stays as history); "
                + fresh + " new; " + leftAlone + " cancelled since (left alone); simulated hostel rooms left untouched (no slot, no queue): " + simulatedLeft);
        Map<Target, List<Person>> plan = castPlan(candidates);
        int entries = 0;
        out.add("(the exact times of new slots are chosen at generation time by the booking rules; the cast list below does not depend on them)");
        out.add("cast queues: " + plan.size() + " resources (limit " + castResources + "); entries per resource below (FIFO: the people already waiting stay first)");
        for (var entry : plan.entrySet()) {
            entries += entry.getValue().size();
            out.add("  " + entry.getKey().name() + " [" + entry.getKey().category() + "] <- "
                    + entry.getValue().stream().map(Person::name).collect(java.util.stream.Collectors.joining(", ")));
        }
        out.add("cast waitlist entries that would be added: up to " + entries + " (entries that already exist are skipped); no reservation, offer or notification is created for them");
        out.addAll(cleanupScope());
        return out;
    }

    // ---- the occupied slot and the queue ----------------------------------------------------------------------------

    /** What the booker's showcase reservation(s) on a resource look like now. */
    private record Holder(String kind, Slot slot, String nextKey) {
    }

    /**
     * ACTIVE: the latest showcase slot is confirmed and still ahead (reuse it). ENDED: it has passed, so a fresh slot is made under a new
     * idempotency key (the old reservation and its entries stay as history). CANCELLED: someone cancelled it (for example while demonstrating an
     * offer): leave it alone. NONE: no showcase slot yet.
     */
    private Holder holderState(Target target, UUID booker) {
        String base = "showcase-" + target.id();
        if (booker == null) {
            return new Holder("NONE", null, base);
        }
        var rows = jdbc.query("""
                select starts_at, ends_at, status from reservations
                where user_id = ? and (idempotency_key = ? or idempotency_key like ?) order by ends_at desc
                """, (rs, i) -> new Object[] { rs.getTimestamp("starts_at").toInstant(), rs.getTimestamp("ends_at").toInstant(), rs.getString("status") },
                booker, base, base + "-%");
        if (rows.isEmpty()) {
            return new Holder("NONE", null, base);
        }
        Object[] latest = rows.get(0);
        Slot slot = new Slot((Instant) latest[0], (Instant) latest[1]);
        if (!"CONFIRMED".equals(latest[2])) {
            return new Holder("CANCELLED", slot, base);
        }
        return slot.end().isAfter(clock.instant()) ? new Holder("ACTIVE", slot, base) : new Holder("ENDED", slot, base + "-" + rows.size());
    }

    private Slot holderSlot(Target target, UUID booker, int index, int[] n) {
        Holder state = holderState(target, booker);
        String key = state.nextKey();
        if ("ACTIVE".equals(state.kind())) {
            n[3]++;
            return state.slot();
        }
        if ("CANCELLED".equals(state.kind())) {
            return null; // generated earlier and cancelled since: leave it alone
        }
        if (SimulatedFacility.isSimulated(target.category())) {
            return null; // hostel guest rooms: only a slot that is still ahead is reused; no new occupied slot is ever created
        }
        ZoneId zone = ZoneId.of(target.zone());
        Rules rules = policies.findById(target.id()).map(ReservationPolicy::rules).orElse(ReservationPolicy.DEFAULTS);
        for (Slot candidate : candidates(target, zone, rules, index)) {
            try {
                asUser(booker, () -> reservations.book(
                        new BookReservationRequest(target.id(), candidate.start().toString(), candidate.end().toString()), key));
                n[2]++;
                return candidate;
            } catch (ConflictException | BusinessRuleException ex) {
                // taken, closed, under maintenance, too soon ...: try the next candidate
            }
        }
        return null;
    }

    /** Future slots inside the resource's weekly schedule, on its slot grid, within notice and advance limits. */
    private List<Slot> candidates(Target target, ZoneId zone, Rules rules, int index) {
        var schedule = jdbc.query("select day_of_week, opens_at, closes_at from resource_schedules where resource_id = ?",
                (rs, i) -> new Object[] { rs.getInt("day_of_week"), rs.getObject("opens_at", LocalTime.class),
                        rs.getObject("closes_at", LocalTime.class) },
                target.id());
        int slotMinutes = rules.slotMinutes();
        int duration = Math.max(rules.minDurationMinutes(), slotMinutes);
        duration = ((duration + slotMinutes - 1) / slotMinutes) * slotMinutes;
        Instant now = clock.instant();
        Instant earliest = now.plus(rules.minNoticeMinutes(), ChronoUnit.MINUTES).plus(1, ChronoUnit.HOURS);
        Instant latest = now.plus(rules.maxAdvanceDays(), ChronoUnit.DAYS);
        LocalDate today = LocalDate.now(clock.withZone(zone));
        List<Slot> slots = new ArrayList<>();
        int firstOffset = 2 + index % 3;
        for (int offset = firstOffset; offset <= firstOffset + 12 && slots.size() < 12; offset++) {
            LocalDate date = today.plusDays(offset);
            DayOfWeek day = date.getDayOfWeek();
            for (Object[] row : schedule) {
                if ((int) row[0] != day.getValue()) {
                    continue;
                }
                LocalTime opens = (LocalTime) row[1];
                LocalTime closes = (LocalTime) row[2];
                LocalTime start = alignUp(opens.isBefore(LocalTime.of(10, 0)) ? LocalTime.of(10, 0) : opens, slotMinutes);
                if (start.plusMinutes(duration).isAfter(closes) || start.plusMinutes(duration).isBefore(start)) {
                    start = alignUp(opens, slotMinutes);
                }
                if (start.plusMinutes(duration).isAfter(closes) || start.plusMinutes(duration).isBefore(start)) {
                    continue;
                }
                Instant from = LocalDateTime.of(date, start).atZone(zone).toInstant();
                Instant to = from.plus(duration, ChronoUnit.MINUTES);
                if (!from.isBefore(earliest) && !from.isAfter(latest)) {
                    slots.add(new Slot(from, to));
                }
            }
        }
        return slots;
    }

    private static LocalTime alignUp(LocalTime time, int slotMinutes) {
        int minutes = time.getHour() * 60 + time.getMinute();
        int aligned = ((minutes + slotMinutes - 1) / slotMinutes) * slotMinutes;
        return aligned >= 24 * 60 ? LocalTime.of(23, 59) : LocalTime.of(aligned / 60, aligned % 60);
    }

    private void joinOnce(Target target, UUID waiter, Slot slot, int[] n) {
        Integer existing = jdbc.queryForObject("""
                select count(*) from waitlist_entries
                where user_id = ? and resource_id = ? and starts_at = ? and ends_at = ?
                """, Integer.class, waiter, target.id(), java.sql.Timestamp.from(slot.start()), java.sql.Timestamp.from(slot.end()));
        if (existing != null && existing > 0) {
            n[5]++;
            return;
        }
        try {
            asUser(waiter, () -> waitlist.join(target.id(),
                    new JoinWaitlistRequest(slot.start().toString(), slot.end().toString())));
            n[4]++;
        } catch (ConflictException | BusinessRuleException ex) {
            log.warn("Showcase waitlist: an entry was refused by the business rules ({}).", ex.getClass().getSimpleName());
        }
    }

    private <T> T asUser(UUID userId, Supplier<T> action) {
        User user = users.findById(userId).orElseThrow();
        SecurityContext previous = SecurityContextHolder.getContext();
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(new AccountUserDetails(user), null, List.of()));
        SecurityContextHolder.setContext(context);
        try {
            return action.get();
        } finally {
            SecurityContextHolder.setContext(previous);
        }
    }

    // ---- inspect ----------------------------------------------------------------------------------------------------

    /** Read-only summary lines (no passwords, no secrets). */
    public List<String> inspect() {
        List<String> out = new ArrayList<>();
        out.add("showcase users: " + count("select count(*) from users where email like '%" + DOMAIN + "'"));
        out.add("showcase memberships: " + count("select count(*) from organization_members m join users u on u.id = m.user_id where u.email like '%" + DOMAIN + "'"));
        out.add("showcase holder reservations: " + count("select count(*) from reservations r join users u on u.id = r.user_id where u.email like '%" + DOMAIN + "'"));
        out.add("showcase waitlist entries: " + count("select count(*) from waitlist_entries w join users u on u.id = w.user_id where u.email like '%" + DOMAIN + "'"));
        out.add("resources with showcase entries: " + count("select count(distinct w.resource_id) from waitlist_entries w join users u on u.id = w.user_id where u.email like '%" + DOMAIN + "'"));
        out.add("showcase notifications: " + count("select count(*) from notifications n join users u on u.id = n.user_id where u.email like '%" + DOMAIN + "'"));
        out.add("per resource (organization | resource | local slot | FIFO queue of showcase waiters):");
        out.addAll(jdbc.query("""
                select o.slug, r.name, r.time_zone, w.starts_at, w.ends_at,
                       string_agg(substring(u.email from '^(?:showcase\\.|cast\\.)?([^@]*)@'), ' > ' order by w.created_at, w.id) as queue
                from waitlist_entries w
                join users u on u.id = w.user_id and u.email like '%@waitlist.demo.test'
                join resources r on r.id = w.resource_id
                join organizations o on o.id = r.organization_id
                where w.status in ('WAITING', 'OFFERED')
                group by o.slug, r.name, r.time_zone, w.starts_at, w.ends_at
                order by o.slug, r.name, w.starts_at
                """, (rs, i) -> "  " + rs.getString("slug") + " | " + rs.getString("name") + " | "
                + rs.getTimestamp("starts_at").toInstant().atZone(ZoneId.of(rs.getString("time_zone"))).toLocalDateTime() + " "
                + rs.getString("time_zone") + " | " + rs.getString("queue")));
        out.addAll(cleanupScope());
        return out;
    }

    private int count(String sql) {
        Integer value = jdbc.queryForObject(sql, Integer.class);
        return value == null ? 0 : value;
    }

    // ---- cleanup ----------------------------------------------------------------------------------------------------

    /** The accounts this generator owns and cleanup may remove: exactly the cast members that exist (same e-mail AND same full name). */
    private List<UUID> ownedCastIds() {
        List<UUID> ids = new ArrayList<>();
        for (Person person : CAST) {
            ids.addAll(jdbc.queryForList("select id from users where email = ? and full_name = ?", UUID.class, person.email(), person.name()));
        }
        return ids;
    }

    private static String inList(List<UUID> ids) {
        return ids.stream().map(id -> "'" + id + "'").collect(java.util.stream.Collectors.joining(", "));
    }

    /**
     * Read-only: exactly what cleanup would remove (the cast accounts that exist and the records they own) and what it protects (the five
     * original showcase accounts, which share the domain but are never removed by cleanup).
     */
    public List<String> cleanupScope() {
        List<String> out = new ArrayList<>();
        List<UUID> owned = ownedCastIds();
        out.add("cleanup scope: ONLY the " + CAST.size() + " cast accounts (" + CAST_PREFIX + "<first>.<last>" + DOMAIN + ", name must match); an address that merely looks similar is never touched");
        if (owned.isEmpty()) {
            out.add("  eligible for cleanup now: no cast account exists");
        } else {
            String ids = inList(owned);
            for (Person person : CAST) {
                jdbc.query("select id from users where email = ? and full_name = ?", rs -> {
                    UUID id = rs.getObject(1, UUID.class);
                    out.add("  would remove: " + person.email() + " (" + person.name() + ") with "
                            + count("select count(*) from waitlist_entries where user_id = '" + id + "'") + " waitlist entries, "
                            + count("select count(*) from reservations where user_id = '" + id + "'") + " reservations, "
                            + count("select count(*) from organization_members where user_id = '" + id + "'") + " memberships, "
                            + count("select count(*) from notifications where user_id = '" + id + "'") + " notifications");
                }, person.email(), person.name());
            }
            out.add("  total: " + owned.size() + " accounts, " + count("select count(*) from waitlist_entries where user_id in (" + ids + ")") + " entries, "
                    + count("select count(*) from reservations where user_id in (" + ids + ")") + " reservations");
        }
        List<String> originals = new ArrayList<>();
        originals.add(BOOKER_EMAIL);
        for (int i = 1; i <= WAITERS; i++) {
            originals.add(waiterEmail(i));
        }
        for (String email : originals) {
            jdbc.query("select id from users where email = ?", rs -> {
                UUID id = rs.getObject(1, UUID.class);
                out.add("  PROTECTED (never removed): " + email + " with " + count("select count(*) from waitlist_entries where user_id = '" + id + "'")
                        + " entries, " + count("select count(*) from reservations where user_id = '" + id + "'") + " reservations, "
                        + count("select count(*) from organization_members where user_id = '" + id + "'") + " memberships");
            }, email);
        }
        return out;
    }

    /**
     * Removes only what the CAST accounts own: their waitlist entries, their reservations and the accounts themselves (memberships and
     * notifications go with them). The five original showcase accounts and every other account are untouched, whatever their e-mail domain.
     * Needs the exact confirmation text; never run by the generator; safe to repeat (a second run removes nothing).
     */
    public CleanupResult cleanup(String confirmation) {
        if (!CLEANUP_CONFIRMATION.equals(confirmation)) {
            throw new IllegalStateException("Cleanup needs slotwise.showcase.waitlist.confirm=" + CLEANUP_CONFIRMATION + ".");
        }
        return tx.execute(status -> {
            List<UUID> owned = ownedCastIds();
            if (owned.isEmpty()) {
                return new CleanupResult(0, 0, 0);
            }
            String ids = inList(owned);
            int entries = jdbc.update("delete from waitlist_entries where user_id in (" + ids + ")");
            int held = jdbc.update("delete from reservations where user_id in (" + ids + ")");
            int gone = jdbc.update("delete from users where id in (" + ids + ")");
            return new CleanupResult(entries, held, gone);
        });
    }
}
