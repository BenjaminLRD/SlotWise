package com.slotwise.resource;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.slotwise.common.exception.ConflictException;

/**
 * A maintenance period would overlap reservations that are still to happen. Maintenance never cancels or moves a
 * reservation, so the operation is refused and the manager is told which time ranges are in the way. Only the time
 * ranges are reported (never who booked them, nor a reservation id): the same rule for administrators and managers.
 *
 * @param conflicts the affected reservations as bare time ranges, earliest first
 */
public class MaintenanceConflictException extends ConflictException {

    /** One affected reservation: exact instants plus the same range as a human label in the resource's time zone. */
    public record Conflict(Instant startsAt, Instant endsAt, String label) {
    }

    private final int total;
    private final List<Conflict> conflicts;

    /** @param total how many reservations are in the way; {@code conflicts} lists at most the first few of them */
    public MaintenanceConflictException(String message, int total, List<Conflict> conflicts) {
        super(message);
        this.total = total;
        this.conflicts = List.copyOf(conflicts);
    }

    public int total() {
        return total;
    }

    public List<Conflict> conflicts() {
        return conflicts;
    }

    @Override
    public Map<String, Object> details() {
        return Map.of("conflictCount", total, "conflicts", conflicts.stream()
                .map(c -> Map.of("startsAt", c.startsAt().toString(), "endsAt", c.endsAt().toString())).toList());
    }
}
