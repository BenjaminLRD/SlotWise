package com.slotwise.identity;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;

/**
 * Password policy: at least {@value ValidPasswordValidator#MIN_CHARS} characters and at most
 * {@value ValidPasswordValidator#MAX_BYTES} UTF-8 bytes (BCrypt ignores anything beyond 72 bytes).
 */
@Documented
@Constraint(validatedBy = ValidPasswordValidator.class)
@Target({ ElementType.FIELD, ElementType.PARAMETER, ElementType.METHOD, ElementType.RECORD_COMPONENT })
@Retention(RetentionPolicy.RUNTIME)
public @interface ValidPassword {

    String message() default "Password must be at least 10 characters and at most 72 bytes long";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
