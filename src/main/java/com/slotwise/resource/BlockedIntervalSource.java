package com.slotwise.resource;

import java.util.List;
import java.util.UUID;

/**
 * A module-neutral way to say "this resource is also blocked during these intervals". The reservation module
 * implements it with its confirmed reservations; {@link AvailabilityService} subtracts whatever the registered
 * sources report, next to maintenance. It exists so that the resource module never depends on reservations.
 */
public interface BlockedIntervalSource {

    /** Blocked intervals of the resource that intersect the half-open {@code window}. */
    List<TimeInterval> blockedIntervals(UUID resourceId, TimeInterval window);
}
