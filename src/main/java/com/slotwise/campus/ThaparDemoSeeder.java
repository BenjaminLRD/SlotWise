package com.slotwise.campus;

import static com.slotwise.campus.CampusService.LIBRARY;
import static com.slotwise.campus.CampusService.SEAT_CATEGORY;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.slotwise.identity.User;
import com.slotwise.identity.UserRepository;
import com.slotwise.organization.Organization;
import com.slotwise.organization.OrganizationMember;
import com.slotwise.organization.OrganizationMemberRepository;
import com.slotwise.organization.OrganizationRepository;
import com.slotwise.organization.Role;
import com.slotwise.reservation.ReservationPolicy;
import com.slotwise.reservation.ReservationPolicy.Rules;
import com.slotwise.reservation.ReservationPolicyRepository;
import com.slotwise.resource.ManagerAssignment;
import com.slotwise.resource.ManagerAssignmentRepository;
import com.slotwise.resource.Resource;
import com.slotwise.resource.ResourceRepository;
import com.slotwise.resource.ScheduleEntry;
import com.slotwise.resource.ScheduleRepository;

/**
 * Adds the Thapar Institute (TIET, Patiala) demonstration organization. It is strictly additive and idempotent: every
 * organization, user, membership, resource, schedule, policy and manager assignment is looked up first and created only
 * when missing, nothing is updated or deleted, and no other organization is touched. A second run changes nothing.
 *
 * <p>It uses the repositories directly (the public services authorize against a signed-in caller) inside one
 * transaction, so a failure leaves nothing half-seeded. The bean only exists when {@code slotwise.campus.thapar-demo.enabled}
 * is {@code true}, and it refuses to run under the {@code prod} profile. The inventory,
 * what is verified and what is illustrative, is documented in {@code docs/thapar-campus-inventory.md}; schedules and booking
 * policies here are demonstration configuration, not TIET policy.
 */
@Service
@ConditionalOnProperty(prefix = "slotwise.campus.thapar-demo", name = "enabled", havingValue = "true")
public class ThaparDemoSeeder {

    private static final Logger log = LoggerFactory.getLogger(ThaparDemoSeeder.class);

    public static final String SLUG = "tiet-patiala";
    public static final String NAME = "Thapar Institute of Engineering & Technology (TIET) — Patiala Campus";
    public static final String TIME_ZONE = "Asia/Kolkata";

    /** What one run created (all zero on a repeat run). */
    public record Result(boolean organizationCreated, int usersCreated, int membershipsCreated, int resourcesCreated,
            int schedulesCreated, int policiesCreated, int assignmentsCreated) {
        public boolean changedAnything() {
            return organizationCreated || usersCreated + membershipsCreated + resourcesCreated + schedulesCreated
                    + policiesCreated + assignmentsCreated > 0;
        }
    }

    // ---- demonstration schedules and booking policies (assumptions, not TIET policy) ----------------------------
    private static final Set<DayOfWeek> MON_SAT = EnumSet.range(DayOfWeek.MONDAY, DayOfWeek.SATURDAY);
    private static final Set<DayOfWeek> MON_FRI = EnumSet.range(DayOfWeek.MONDAY, DayOfWeek.FRIDAY);
    private static final Set<DayOfWeek> EVERY_DAY = EnumSet.allOf(DayOfWeek.class);

    private static final Rules SEAT_RULES = new Rules(60, 240, 30, 7, 15, 15, 1);
    private static final Rules GD_RULES = new Rules(30, 120, 30, 7, 15, 30, 2);
    private static final Rules PRACTICE_RULES = new Rules(30, 60, 30, 7, 15, 30, 1);
    private static final Rules SEMINAR_RULES = new Rules(60, 240, 30, 30, 1440, 240, 2);
    private static final Rules LECTURE_RULES = new Rules(60, 180, 60, 14, 120, 120, 2);
    private static final Rules LAB_RULES = new Rules(60, 120, 60, 14, 1440, 240, 1);
    private static final Rules ELC_RULES = new Rules(60, 180, 60, 14, 240, 120, 2);
    static final Rules GUEST_RULES = new Rules(240, 1380, 60, 14, 720, 360, 1);

    private enum Staff {
        LIBRARIAN("librarian@thapar.demo.test", "Library Desk (demo)"),
        LECTURE("lecture.scheduler@thapar.demo.test", "Lecture Scheduling Desk (demo)"),
        CSED("csed.coordinator@thapar.demo.test", "CSED Lab Coordinator (demo)"),
        ELC("elc.coordinator@thapar.demo.test", "ELC Coordinator (demo)"),
        HOSTEL("hostel.office@thapar.demo.test", "Hostel Office (demo)");

        final String email;
        final String fullName;

        Staff(String email, String fullName) {
            this.email = email;
            this.fullName = fullName;
        }
    }

    private static final List<String[]> STUDENTS = List.of(
            new String[] { "student.one@thapar.demo.test", "Demo Student One" },
            new String[] { "student.two@thapar.demo.test", "Demo Student Two" },
            new String[] { "student.three@thapar.demo.test", "Demo Student Three" });

    private record Spec(String name, String category, String location, int capacity, String description,
            Set<DayOfWeek> days, LocalTime opens, LocalTime closes, Rules rules, Staff manager) {
    }

    private final OrganizationRepository organizations;
    private final OrganizationMemberRepository members;
    private final UserRepository users;
    private final ResourceRepository resources;
    private final ScheduleRepository schedules;
    private final ReservationPolicyRepository policies;
    private final ManagerAssignmentRepository assignments;
    private final PasswordEncoder passwordEncoder;
    private final Environment environment;
    private final String password;
    private final String adminEmail;

    ThaparDemoSeeder(OrganizationRepository organizations, OrganizationMemberRepository members, UserRepository users,
            ResourceRepository resources, ScheduleRepository schedules, ReservationPolicyRepository policies,
            ManagerAssignmentRepository assignments, PasswordEncoder passwordEncoder, Environment environment,
            @Value("${slotwise.campus.thapar-demo.password:}") String password,
            @Value("${slotwise.campus.thapar-demo.admin-email:admin@demo.test}") String adminEmail) {
        this.organizations = organizations;
        this.members = members;
        this.users = users;
        this.resources = resources;
        this.schedules = schedules;
        this.policies = policies;
        this.assignments = assignments;
        this.passwordEncoder = passwordEncoder;
        this.environment = environment;
        this.password = requirePassword(password);
        this.adminEmail = adminEmail;
    }

    /**
     * The seeded accounts need a password that the operator supplies; there is deliberately no built-in default, so no known password can
     * ever be created by accident. This bean exists only when the Thapar switch is on, so a normal start is unaffected. The message never
     * contains the value.
     */
    static String requirePassword(String password) {
        if (password == null || password.isBlank()) {
            throw new IllegalStateException("The Thapar demonstration is enabled but no password is configured. Set the environment variable "
                    + "SLOTWISE_CAMPUS_THAPAR_DEMO_PASSWORD (property slotwise.campus.thapar-demo.password) to a password of 10 to 72 bytes "
                    + "for this start; there is no default. See docs/thapar-campus-inventory.md.");
        }
        int bytes = password.getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
        if (password.length() < 10 || bytes > 72) {
            throw new IllegalStateException("The configured Thapar demonstration password is not acceptable: it must be at least 10 characters "
                    + "and at most 72 UTF-8 bytes (the application's password rule).");
        }
        return password;
    }

    @Transactional
    public Result seed() {
        if (environment.acceptsProfiles(Profiles.of("prod"))) {
            throw new IllegalStateException("The Thapar demonstration data must not be seeded under the prod profile.");
        }
        int[] n = new int[6]; // users, memberships, resources, schedules, policies, assignments

        boolean organizationCreated = false;
        Organization organization = organizations.findBySlug(SLUG).orElse(null);
        if (organization == null) {
            organization = new Organization(NAME, SLUG, "Demonstration campus built on SlotWise. Facility names come from "
                    + "public TIET sources where they exist; counts, capacities, schedules and booking rules are "
                    + "demonstration configuration, not TIET policy. See docs/thapar-campus-inventory.md.");
            organization.changeTimeZone(TIME_ZONE);
            organization = organizations.saveAndFlush(organization);
            organizationCreated = true;
        }

        // People. The existing demo administrator joins as an administrator; its other memberships are untouched.
        User admin = user(adminEmail, "Demo Admin", n);
        ensureMember(organization, admin, Role.ADMIN, n);
        Map<Staff, User> staff = new HashMap<>();
        for (Staff s : Staff.values()) {
            User u = user(s.email, s.fullName, n);
            staff.put(s, u);
            ensureMember(organization, u, Role.RESOURCE_MANAGER, n);
        }
        for (String[] student : STUDENTS) {
            ensureMember(organization, user(student[0], student[1], n), Role.USER, n);
        }

        // Resources, each with an opening schedule, a booking policy and (where there is one) a responsible manager.
        for (Spec spec : inventory()) {
            Resource resource = resources.findByOrganizationIdAndNameIgnoreCase(organization.getId(), spec.name()).orElse(null);
            if (resource == null) {
                resource = resources.saveAndFlush(new Resource(organization.getId(), spec.name(), spec.description(),
                        spec.category(), spec.location(), spec.capacity(), TIME_ZONE));
                n[2]++;
            }
            if (schedules.findAllForResource(resource.getId()).isEmpty()) {
                for (DayOfWeek day : spec.days()) {
                    schedules.save(new ScheduleEntry(resource.getId(), day, spec.opens(), spec.closes()));
                }
                n[3]++;
            }
            if (!policies.existsById(resource.getId())) {
                policies.save(new ReservationPolicy(resource.getId(), spec.rules(), admin.getId()));
                n[4]++;
            }
            if (spec.manager() != null) {
                User manager = staff.get(spec.manager());
                if (!assignments.existsByResourceIdAndUserId(resource.getId(), manager.getId())) {
                    assignments.save(new ManagerAssignment(organization.getId(), resource.getId(), manager.getId(), admin.getId()));
                    n[5]++;
                }
            }
        }
        Result result = new Result(organizationCreated, n[0], n[1], n[2], n[3], n[4], n[5]);
        log.info("Thapar demo data: {}", result.changedAnything() ? result : "already present, nothing changed");
        return result;
    }

    private User user(String email, String fullName, int[] n) {
        return users.findByEmail(email).orElseGet(() -> {
            n[0]++;
            return users.saveAndFlush(new User(email, fullName, passwordEncoder.encode(password)));
        });
    }

    private void ensureMember(Organization organization, User user, Role role, int[] n) {
        if (!members.existsByOrganizationIdAndUserId(organization.getId(), user.getId())) {
            members.saveAndFlush(new OrganizationMember(organization, user, role));
            n[1]++;
        }
    }

    // ---- the inventory ----------------------------------------------------------------------------------------

    private static final String DEMO = " Demonstration configuration.";

    private List<Spec> inventory() {
        List<Spec> all = new ArrayList<>();
        LocalTime nine = LocalTime.of(9, 0);
        LocalTime eight = LocalTime.of(8, 0);

        // Nava Nalanda Central Library: seats on the four user-facing floors (illustrative inventory: 10 per floor).
        String[][] floors = { { "G", "Ground floor" }, { "F1", "First floor" }, { "F2", "Second floor" }, { "F3", "Third floor" } };
        for (String[] floor : floors) {
            for (int i = 1; i <= 10; i++) {
                String id = String.format("%s-%02d", floor[0], i);
                all.add(new Spec("Seat " + id, SEAT_CATEGORY, LIBRARY + " · " + floor[1], 1,
                        "Individual study seat " + id + " on the " + floor[1].toLowerCase() + ". Illustrative seat inventory: "
                                + "the library's real seating capacity is not published as a seat count." + DEMO,
                        MON_SAT, eight, LocalTime.of(20, 0), SEAT_RULES, Staff.LIBRARIAN));
            }
        }
        // Group Discussion Rooms: 13 per the library service page; the floor-wise document places 11 (1 + 2 + 3 + 5).
        String[][] gd = { { "GD Room G-1", "Ground floor" }, { "GD Room 1-1", "First floor" }, { "GD Room 1-2", "First floor" },
                { "GD Room 2-1", "Second floor" }, { "GD Room 2-2", "Second floor" }, { "GD Room 2-3", "Second floor" },
                { "GD Room 3-1", "Third floor" }, { "GD Room 3-2", "Third floor" }, { "GD Room 3-3", "Third floor" },
                { "GD Room 3-4", "Third floor" }, { "GD Room 3-5", "Third floor" } };
        for (String[] room : gd) {
            all.add(new Spec(room[0], "Library discussion room", LIBRARY + " · " + room[1], 6,
                    "Group Discussion Room on the " + room[1].toLowerCase() + ". The floor comes from the library's floor-wise "
                            + "document as supplied to the project (not independently re-checked); the room number is a demo label "
                            + "and the capacity of 6 is a demo value (not published)." + DEMO,
                    MON_SAT, eight, LocalTime.of(20, 0), GD_RULES, Staff.LIBRARIAN));
        }
        for (int extra = 12; extra <= 13; extra++) {
            all.add(new Spec("GD Room " + extra + " (floor not confirmed)", "Library discussion room",
                    LIBRARY + " · Floor not confirmed", 6,
                    "The library service page states 13 dedicated Group Discussion Rooms but the floor-wise document places "
                            + "only 11. This is one of the two unplaced rooms; its floor is unconfirmed. Capacity is a demo value."
                            + DEMO,
                    MON_SAT, eight, LocalTime.of(20, 0), GD_RULES, Staff.LIBRARIAN));
        }
        all.add(new Spec("Library Seminar Hall", "Seminar hall", LIBRARY + " · Third floor", 80,
                "The library's seminar hall (80 seats, published on the library's services page) with LED projector, automated "
                        + "screen, sound system and microphones. Its third-floor position comes from the floor-wise document as supplied "
                        + "to the project." + DEMO,
                MON_SAT, nine, LocalTime.of(18, 0), SEMINAR_RULES, Staff.LIBRARIAN));
        all.add(new Spec("Presentation Practice Room", "Library discussion room", LIBRARY + " · Second floor", 8,
                "Space for practising presentations. Its existence and second-floor position come from the floor-wise document as "
                        + "supplied to the project; that students may book it is inferred from the library's statement about a facility "
                        + "for students. Capacity is a demo value." + DEMO,
                MON_SAT, eight, LocalTime.of(20, 0), PRACTICE_RULES, Staff.LIBRARIAN));

        // Lecture theatres and LP rooms (names from official pages and the campus map; capacities are demo values).
        all.add(new Spec("LT101", "Lecture theatre", "Lecture Theatres (LT) · Learning Centre", 150,
                "Lecture theatre LT101 in the Learning Centre (the name and place are on an official ELC activity page). That "
                        + "it stands at the map's \"LT\" building is an inference. Real capacity is not published; 150 is a demo value."
                        + DEMO,
                MON_SAT, eight, LocalTime.of(18, 0), LECTURE_RULES, Staff.LECTURE));
        for (String lp : List.of("LP-101", "LP-102", "LP-103")) {
            all.add(new Spec(lp, "Lecture room", "LP 101-103 · " + lp,  60,
                    "Lecture room " + lp + " (named in an official TIET report found through search; its place on the map is read "
                            + "from the supplied map). Real capacity is not published; 60 is a demo value."
                            + DEMO, MON_SAT, eight, LocalTime.of(18, 0), LECTURE_RULES, Staff.LECTURE));
        }
        for (String lp : List.of("LP-110", "LP-111")) {
            all.add(new Spec(lp, "Lecture room", "LP 110-111 · " + lp, 60,
                    "Lecture room " + lp + " (known only from the supplied campus map, not from a written official source). Real "
                            + "capacity is not published; 60 is a demo value."
                            + DEMO, MON_SAT, eight, LocalTime.of(18, 0), LECTURE_RULES, Staff.LECTURE));
        }

        // CSED: five Programming Labs of the CS Block (names, rooms and system counts from the CSED computing facilities page).
        Object[][] labs = { { "Programming Lab I", "L007", "Level 00", 30 }, { "Programming Lab II", "L008", "Level 00", 30 },
                { "Programming Lab III", "L010", "Level 00", 28 }, { "Programming Lab IV", "L011", "Level 00", 28 },
                { "Programming Lab V", "L208", "Level 02", 30 } };
        for (Object[] lab : labs) {
            all.add(new Spec(lab[0] + " (" + lab[1] + ")", "CSED lab", "CS Block (CSED) · " + lab[2], (int) lab[3],
                    "Teaching laboratory " + lab[0] + ", room " + lab[1] + ", " + lab[2] + ", CS Block, " + lab[3]
                            + " computers (CSED page). Normally timetabled: extra sessions here are subject to the lab coordinator."
                            + " Research, security, HPC and doctoral labs are deliberately not listed." + DEMO,
                    MON_SAT, nine, LocalTime.of(17, 30), LAB_RULES, Staff.CSED));
        }

        // ELC: no public room inventory exists; two clearly illustrative project rooms. Specialist ELC labs are not listed.
        for (String room : List.of("A", "B")) {
            all.add(new Spec("ELC Project Room " + room + " (illustrative)", "ELC space",
                    "Experiential Learning Centre (not marked on the map)", 12,
                    "Illustrative project room: TIET does not publish the Experiential Learning Centre's room list. The "
                            + "PCB prototyping lab and the Central Workshop that support it are not offered for general booking."
                            + DEMO, MON_FRI, nine, LocalTime.of(17, 0), ELC_RULES, Staff.ELC));
        }

        // Hostel guest rooms: two illustrative rooms in each of the sixteen hostels on the campus map (counts are not published).
        for (HostelGuestRooms.Room room : HostelGuestRooms.all()) {
            all.add(new Spec(room.name(), ResourceNotices.GUEST_ROOM_CATEGORY, room.location(), 2, room.description(),
                    EVERY_DAY, LocalTime.of(0, 0), LocalTime.of(23, 59), GUEST_RULES, Staff.HOSTEL));
        }
        return all;
    }

    /** For tests: the names of everything this seeder creates, in order. */
    List<String> resourceNames() {
        return inventory().stream().map(Spec::name).toList();
    }

    /** The id of a seeded user, for tests and tooling. */
    UUID userId(String email) {
        return users.findByEmail(email).map(User::getId).orElseThrow();
    }
}
