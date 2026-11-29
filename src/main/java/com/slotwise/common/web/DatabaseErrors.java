package com.slotwise.common.web;

import java.sql.SQLException;

import org.hibernate.exception.ConstraintViolationException;
import org.slf4j.Logger;

/**
 * Logging of database failures without personal data. PostgreSQL error messages quote the offending values
 * ("Detail: Key (email)=(alice@example.com) already exists."), and a logged exception prints its message, so a plain
 * {@code log.warn("...", ex)} would write email addresses into the log. These helpers log what is useful for diagnosis
 * (SQLSTATE and constraint name) and never the message text of a database exception.
 */
public final class DatabaseErrors {

    private DatabaseErrors() {
    }

    /** A one-line, value-free description, e.g. {@code constraint=uq_users_email sqlState=23505}; null if no database exception is involved. */
    public static String describe(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause() == cause ? null : cause.getCause()) {
            if (cause instanceof ConstraintViolationException violation) {
                return "constraint=" + violation.getConstraintName() + " sqlState=" + violation.getSQLState();
            }
            if (cause instanceof SQLException sql) {
                return "sqlState=" + sql.getSQLState() + " (" + sql.getClass().getSimpleName() + ")";
            }
        }
        return null;
    }

    /** Logs a warning about an integrity violation: the description only, no exception message, no stack trace. */
    public static void warnIntegrity(Logger log, String what, Throwable failure) {
        String description = describe(failure);
        log.warn("{}: {}", what, description == null ? failure.getClass().getName() : description);
    }

    /**
     * Logs an unexpected failure with its stack trace, except that when a database exception is involved only the
     * value-free description is logged (the stack trace's messages could quote personal data).
     */
    public static void error(Logger log, String what, Throwable failure) {
        String description = describe(failure);
        if (description == null) {
            log.error(what, failure);
        } else {
            log.error("{} [{}; exception {}: details withheld, they can contain personal data]", what, description,
                    failure.getClass().getName());
        }
    }
}
