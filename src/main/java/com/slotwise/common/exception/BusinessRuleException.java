package com.slotwise.common.exception;

import org.springframework.http.HttpStatus;

/** A well-formed request that violates a business rule. Maps to HTTP 422. */
public class BusinessRuleException extends ApplicationException {

    public BusinessRuleException(String message) {
        super(HttpStatus.UNPROCESSABLE_ENTITY, message);
    }
}
