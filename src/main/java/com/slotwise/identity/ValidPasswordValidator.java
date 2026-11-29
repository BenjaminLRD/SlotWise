package com.slotwise.identity;

import java.nio.charset.StandardCharsets;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;

public class ValidPasswordValidator implements ConstraintValidator<ValidPassword, String> {

    static final int MIN_CHARS = 10;
    static final int MAX_BYTES = 72;

    @Override
    public boolean isValid(String password, ConstraintValidatorContext context) {
        if (password == null) {
            return true; // presence is the job of @NotBlank
        }
        return password.codePointCount(0, password.length()) >= MIN_CHARS
                && password.getBytes(StandardCharsets.UTF_8).length <= MAX_BYTES;
    }
}
