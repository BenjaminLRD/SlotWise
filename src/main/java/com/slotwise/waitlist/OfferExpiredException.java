package com.slotwise.waitlist;

import org.springframework.http.HttpStatus;

import com.slotwise.common.exception.ApplicationException;

/** The offer ran out before it was accepted. HTTP 410 Gone: the offer existed but is permanently over. */
public class OfferExpiredException extends ApplicationException {

    public OfferExpiredException() {
        super(HttpStatus.GONE, "This offer has expired and the time was released.");
    }
}
