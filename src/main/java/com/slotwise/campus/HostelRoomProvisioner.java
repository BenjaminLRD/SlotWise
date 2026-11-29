package com.slotwise.campus;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import com.slotwise.identity.UserRepository;
import com.slotwise.organization.Organization;
import com.slotwise.organization.OrganizationRepository;
import com.slotwise.reservation.ReservationPolicy;
import com.slotwise.reservation.ReservationPolicyRepository;
import com.slotwise.resource.ManagerAssignment;
import com.slotwise.resource.ManagerAssignmentRepository;
import com.slotwise.resource.Resource;
import com.slotwise.resource.ResourceRepository;
import com.slotwise.resource.ScheduleEntry;
import com.slotwise.resource.ScheduleRepository;

/**
 * Brings an EXISTING Thapar demonstration database to the full guest-room inventory (two illustrative rooms in each of the
 * sixteen hostels) without running the normal seeder. <b>Explicitly opt-in</b>: the bean exists only when
 * {@code slotwise.campus.hostel-rooms.enabled=true}; the one-shot command line is {@link HostelRoomProvisionerRunner}.
 *
 * <p>Strictly additive and narrow: it only ever creates hostel guest rooms (category "Hostel guest room") that are missing,
 * each with its weekly schedule, booking policy and the hostel office's manager assignment, exactly as the seeder does. Rooms
 * that exist (Hostels I and N) are found by name and left untouched; no other resource, user, membership, reservation or
 * waitlist entry is read for change, updated or deleted. A second run changes nothing. It refuses the {@code prod} profile.
 */
@Component
@ConditionalOnProperty(prefix = "slotwise.campus.hostel-rooms", name = "enabled", havingValue = "true")
public class HostelRoomProvisioner {

    private static final Logger log = LoggerFactory.getLogger(HostelRoomProvisioner.class);
    static final String HOSTEL_OFFICE = "hostel.office@thapar.demo.test";

    public record Result(int roomsCreated, int roomsAlreadyPresent, int schedulesCreated, int policiesCreated,
            int assignmentsCreated) {
        public boolean changedAnything() {
            return roomsCreated + schedulesCreated + policiesCreated + assignmentsCreated > 0;
        }
    }

    private final OrganizationRepository organizations;
    private final UserRepository users;
    private final ResourceRepository resources;
    private final ScheduleRepository schedules;
    private final ReservationPolicyRepository policies;
    private final ManagerAssignmentRepository assignments;
    private final Environment environment;
    private final TransactionTemplate tx;
    private final String adminEmail;

    HostelRoomProvisioner(OrganizationRepository organizations, UserRepository users, ResourceRepository resources,
            ScheduleRepository schedules, ReservationPolicyRepository policies, ManagerAssignmentRepository assignments,
            Environment environment, TransactionTemplate tx,
            @Value("${slotwise.campus.thapar-demo.admin-email:admin@demo.test}") String adminEmail) {
        this.organizations = organizations;
        this.users = users;
        this.resources = resources;
        this.schedules = schedules;
        this.policies = policies;
        this.assignments = assignments;
        this.environment = environment;
        this.tx = tx;
        this.adminEmail = adminEmail;
    }

    /** Creates the missing guest rooms in one transaction: all or nothing. */
    public Result provision() {
        if (environment.acceptsProfiles(Profiles.of("prod"))) {
            throw new IllegalStateException("The hostel guest rooms must not be provisioned under the prod profile.");
        }
        return tx.execute(status -> {
            Organization organization = organizations.findBySlug(ThaparDemoSeeder.SLUG)
                    .orElseThrow(() -> new IllegalStateException("The Thapar organization does not exist: nothing to add rooms to."));
            UUID admin = users.findByEmail(adminEmail)
                    .orElseThrow(() -> new IllegalStateException("The demo administrator does not exist.")).getId();
            UUID office = users.findByEmail(HOSTEL_OFFICE)
                    .orElseThrow(() -> new IllegalStateException("The hostel office account does not exist.")).getId();
            int[] n = new int[5]; // created, present, schedules, policies, assignments
            for (HostelGuestRooms.Room room : HostelGuestRooms.all()) {
                Resource resource = resources.findByOrganizationIdAndNameIgnoreCase(organization.getId(), room.name()).orElse(null);
                if (resource == null) {
                    resource = resources.saveAndFlush(new Resource(organization.getId(), room.name(), room.description(),
                            ResourceNotices.GUEST_ROOM_CATEGORY, room.location(), 2, ThaparDemoSeeder.TIME_ZONE));
                    n[0]++;
                } else {
                    n[1]++;
                }
                if (schedules.findAllForResource(resource.getId()).isEmpty()) {
                    for (DayOfWeek day : DayOfWeek.values()) {
                        schedules.save(new ScheduleEntry(resource.getId(), day, LocalTime.of(0, 0), LocalTime.of(23, 59)));
                    }
                    n[2]++;
                }
                if (!policies.existsById(resource.getId())) {
                    policies.save(new ReservationPolicy(resource.getId(), ThaparDemoSeeder.GUEST_RULES, admin));
                    n[3]++;
                }
                if (!assignments.existsByResourceIdAndUserId(resource.getId(), office)) {
                    assignments.save(new ManagerAssignment(organization.getId(), resource.getId(), office, admin));
                    n[4]++;
                }
            }
            Result result = new Result(n[0], n[1], n[2], n[3], n[4]);
            log.info("Hostel guest rooms: {}", result.changedAnything() ? result : "already complete, nothing changed");
            return result;
        });
    }

    /** Read-only: the hostel guest rooms that exist, per hostel. */
    public List<String> inspect() {
        Organization organization = organizations.findBySlug(ThaparDemoSeeder.SLUG).orElse(null);
        List<String> out = new ArrayList<>();
        if (organization == null) {
            out.add("no Thapar organization");
            return out;
        }
        int total = 0;
        for (HostelGuestRooms.Hostel hostel : HostelGuestRooms.HOSTELS) {
            int found = 0;
            for (HostelGuestRooms.Room room : HostelGuestRooms.all()) {
                if (room.hostel() == hostel && resources.findByOrganizationIdAndNameIgnoreCase(organization.getId(), room.name()).isPresent()) {
                    found++;
                }
            }
            total += found;
            out.add("Hostel " + hostel.letter() + " | " + hostel.building() + " | rooms " + found + " of " + HostelGuestRooms.ROOMS_PER_HOSTEL);
        }
        out.add("total guest rooms: " + total + " of " + HostelGuestRooms.HOSTELS.size() * HostelGuestRooms.ROOMS_PER_HOSTEL);
        return out;
    }
}
