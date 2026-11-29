package com.slotwise.common.exception;

import org.springframework.http.HttpStatus;

/** Base type for expected, client-correctable failures. The message is safe to show to users. */
public abstract class ApplicationException extends RuntimeException {

    private final HttpStatus status;

    protected ApplicationException(HttpStatus status, String message) {
        super(message);
        this.status = status;
    }

    /** Optional machine-readable details, returned as extra members of the problem document (never secrets or personal data). */
    public java.util.Map<String, Object> details() {
        return java.util.Map.of();
    }

    public HttpStatus status() {
        return status;
    }
}
