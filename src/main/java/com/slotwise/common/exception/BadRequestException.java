package com.slotwise.common.exception;

import org.springframework.http.HttpStatus;

/** The request is malformed in a way Bean Validation cannot express (400). */
public class BadRequestException extends ApplicationException {

    public BadRequestException(String message) {
        super(HttpStatus.BAD_REQUEST, message);
    }
}
