package com.slotwise.common.exception;

import org.springframework.http.HttpStatus;

/** The addressed entity does not exist (within the caller's scope). Maps to HTTP 404. */
public class NotFoundException extends ApplicationException {

    public NotFoundException(String message) {
        super(HttpStatus.NOT_FOUND, message);
    }
}
