package com.slotwise.identity.dto;

import com.slotwise.identity.ValidPassword;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record RegisterRequest(
        @NotBlank @Size(max = 100) String fullName,
        @NotBlank @Email @Size(max = 254) String email,
        @NotBlank @ValidPassword String password) {

    /** Surrounding whitespace around the email is a typing slip, not part of the address. */
    public RegisterRequest {
        email = email == null ? null : email.strip();
    }
}
