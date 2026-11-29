package com.slotwise.common;

/**
 * Which resource category is a SIMULATED facility: its bookings run through the ordinary booking engine (so conflict
 * protection is demonstrated for real) but stand for nothing in the real world. Hostel guest rooms are the only such
 * category. This is the single definition used wherever the application words a message or labels a state for a resource
 * (pages, flash messages, waitlist notifications). Ordinary resources get no label and no extra text anywhere.
 */
public final class SimulatedFacility {

    public static final String CATEGORY = "Hostel guest room";

    /** Appended to a notification about a simulated facility. */
    public static final String SUFFIX = " Simulated request: this is a demonstration, not a real hostel approval.";

    private SimulatedFacility() {
    }

    public static boolean isSimulated(String category) {
        return category != null && category.strip().equalsIgnoreCase(CATEGORY);
    }

    /**
     * The user-facing status of a reservation: the stored status for an ordinary resource, and for a simulated facility
     * "SIMULATED REQUEST" (stored CONFIRMED) or "&lt;STATUS&gt; (SIMULATED)". The stored status itself is never changed.
     */
    public static String reservationLabel(String status, boolean simulated) {
        if (!simulated) {
            return status;
        }
        return "CONFIRMED".equals(status) ? "SIMULATED REQUEST" : status + " (SIMULATED)";
    }

    /** The user-facing status of a waitlist entry: the stored status, with " (SIMULATED)" for a simulated facility. */
    public static String waitlistLabel(String status, boolean simulated) {
        return simulated ? status + " (SIMULATED)" : status;
    }

    /** {@link #SUFFIX} for a simulated facility, an empty string for every other resource. */
    public static String suffixFor(String category) {
        return isSimulated(category) ? SUFFIX : "";
    }
}
