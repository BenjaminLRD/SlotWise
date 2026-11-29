package com.slotwise.campus;

import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.slotwise.common.SimulatedFacility;

/**
 * Honest labels that belong next to certain kinds of resource. SlotWise records a booking instantly; some real facilities
 * are approval-based. Templates call {@code ${@resourceNotices.forCategory(category)}} and show the text when it is not
 * empty. Hostel guest rooms are SIMULATED facilities ({@link SimulatedFacility}): everything a user reads about them says
 * "simulated request", and none of the wording below applies to any other resource.
 */
@Component("resourceNotices")
public class ResourceNotices {

    public static final String GUEST_ROOM_CATEGORY = SimulatedFacility.CATEGORY;

    static final String GUEST_ROOM_NOTICE = "Simulated request. In this demo a guest-room booking is confirmed "
            + "instantly, which is not how the institute works: its guest rooms are allotted only on a genuine need basis, "
            + "subject to availability and approval by the concerned authority, and are meant primarily for medical or "
            + "emergency situations. Official pages differ on who may use the facility. Submitting here does not contact "
            + "the hostel office and does not approve any accommodation. This is not a real booking.";

    static final String SIMULATED_RECORDED = "Simulated request recorded. Nothing was sent to the hostel office and no "
            + "accommodation is approved: this is a demonstration, not a real hostel booking.";
    static final String SIMULATED_REPLAYED = "This simulated request was already recorded; here it is. It is not a real hostel booking.";
    static final String SIMULATED_CANCELLED = "The simulated request was cancelled and the time is available again.";

    private final JdbcTemplate jdbc;

    ResourceNotices(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** The notice for a resource category, or an empty string. */
    public String forCategory(String category) {
        return SimulatedFacility.isSimulated(category) ? GUEST_ROOM_NOTICE : "";
    }

    public boolean isSimulated(String category) {
        return SimulatedFacility.isSimulated(category);
    }

    /** The flash message after submitting a booking: the ordinary wording for ordinary resources, the simulated one otherwise. */
    public String bookedMessage(boolean simulated, boolean replayed) {
        if (simulated) {
            return replayed ? SIMULATED_REPLAYED : SIMULATED_RECORDED;
        }
        return replayed ? "This booking was already confirmed; here it is." : "Your reservation is confirmed.";
    }

    public String cancelledMessage(boolean simulated) {
        return simulated ? SIMULATED_CANCELLED : "The reservation was cancelled and the time is available again.";
    }

    public String acceptedMessage(boolean simulated, boolean replayed) {
        if (simulated) {
            return "Simulated offer accepted. No hostel booking exists: this is a demonstration, not a real hostel approval.";
        }
        return replayed ? "You had already accepted this offer; here is your reservation." : "Offer accepted: your reservation is confirmed.";
    }

    /** Whether one resource is a simulated facility (a read-only lookup by id). */
    public boolean isSimulatedResource(UUID resourceId) {
        return resourceId != null && !among(Set.of(resourceId)).isEmpty();
    }

    /** Which of these resources are simulated facilities, for labelling the rows of a list. Read-only; empty input gives empty output. */
    public Set<UUID> among(Collection<UUID> resourceIds) {
        Set<UUID> found = new HashSet<>();
        if (resourceIds == null || resourceIds.isEmpty()) {
            return found;
        }
        UUID[] ids = new HashSet<>(resourceIds).toArray(new UUID[0]);
        jdbc.query(con -> {
            var statement = con.prepareStatement("select id from resources where category = ? and id = any (?)");
            statement.setString(1, SimulatedFacility.CATEGORY);
            statement.setArray(2, con.createArrayOf("uuid", ids));
            return statement;
        }, rs -> {
            found.add(rs.getObject(1, UUID.class));
        });
        return found;
    }
}
