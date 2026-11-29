package com.slotwise.security;

import org.springframework.security.core.AuthenticationException;

/**
 * Thrown instead of checking the password when the sign-in throttle has refused the attempt. It is an
 * {@link AuthenticationException}, so every sign-in path already treats it as "not signed in"; the two entry points
 * turn it into a 429 (JSON) or a redirect to the sign-in page with a generic message. It says nothing about the account.
 */
public class TooManyLoginAttemptsException extends AuthenticationException {

    private final long retryAfterSeconds;

    public TooManyLoginAttemptsException(long retryAfterSeconds) {
        super("Too many sign-in attempts.");
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public long retryAfterSeconds() {
        return retryAfterSeconds;
    }
}
