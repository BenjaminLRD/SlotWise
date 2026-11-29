package com.slotwise.common.exception;

import org.springframework.http.HttpStatus;

/** The request conflicts with existing state, such as a uniqueness violation. Maps to HTTP 409. */
public class ConflictException extends ApplicationException {

    public ConflictException(String message) {
        super(HttpStatus.CONFLICT, message);
    }
}
