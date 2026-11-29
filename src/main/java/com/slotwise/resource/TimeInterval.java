package com.slotwise.resource;

import java.time.Instant;

/**
 * A half-open interval of absolute time, {@code [start, end)}. This is the common currency of the
 * availability calculation: operating hours become intervals, maintenance periods are intervals to subtract,
 * and a future reservation module will contribute more intervals to subtract.
 */
public record TimeInterval(Instant start, Instant end) {

    public TimeInterval {
        if (!start.isBefore(end)) {
            throw new IllegalArgumentException("Interval start must be before its end.");
        }
    }

    public boolean overlaps(TimeInterval other) {
        return start.isBefore(other.end) && other.start.isBefore(end);
    }
}
