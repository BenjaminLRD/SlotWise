package com.slotwise.reservation;

/** Recognises which database constraint a persistence exception came from, by walking the cause chain. */
public final class ConstraintViolations {

    public static final String OVERLAP = "ex_reservations_no_overlap";
    public static final String IDEMPOTENCY = "uq_reservations_user_idempotency";

    private ConstraintViolations() {
    }

    public static boolean violated(Throwable error, String constraintName) {
        for (Throwable cause = error; cause != null; cause = cause.getCause() == cause ? null : cause.getCause()) {
            String message = cause.getMessage();
            if (message != null && message.contains("\"" + constraintName + "\"")) {
                return true;
            }
            if (message != null && message.contains("[" + constraintName + "]")) {
                return true;
            }
        }
        return false;
    }
}
