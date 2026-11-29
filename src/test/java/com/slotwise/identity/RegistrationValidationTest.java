package com.slotwise.identity;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.slotwise.identity.dto.ChangePasswordRequest;
import com.slotwise.identity.dto.RegisterRequest;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;

class RegistrationValidationTest {

    private static ValidatorFactory factory;
    private static Validator validator;

    @BeforeAll
    static void createValidator() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @AfterAll
    static void closeFactory() {
        factory.close();
    }

    private static Set<String> invalidFields(Object request) {
        return validator.validate(request).stream().map(ConstraintViolation::getPropertyPath)
                .map(Object::toString).collect(Collectors.toSet());
    }

    @Test
    void acceptsAWellFormedRegistration() {
        assertThat(invalidFields(new RegisterRequest("Alice Doe", "alice@example.com", "a-long-enough-password")))
                .isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = { "", "   ", "not-an-email", "a@", "@example.com" })
    void rejectsBadEmails(String email) {
        assertThat(invalidFields(new RegisterRequest("Alice", email, "a-long-enough-password"))).contains("email");
    }

    @Test
    void rejectsBlankNameAndOverlongName() {
        assertThat(invalidFields(new RegisterRequest("  ", "a@example.com", "a-long-enough-password")))
                .contains("fullName");
        assertThat(invalidFields(new RegisterRequest("x".repeat(101), "a@example.com", "a-long-enough-password")))
                .contains("fullName");
    }

    @Test
    void rejectsShortPasswords() {
        assertThat(invalidFields(new RegisterRequest("Alice", "a@example.com", "short"))).contains("password");
        assertThat(invalidFields(new RegisterRequest("Alice", "a@example.com", "123456789"))).contains("password");
    }

    @Test
    void acceptsExactlyTheMinimumLength() {
        assertThat(invalidFields(new RegisterRequest("Alice", "a@example.com", "1234567890"))).isEmpty();
    }

    @Test
    void rejectsPasswordsBeyondBcryptsSeventyTwoByteLimit() {
        assertThat(invalidFields(new RegisterRequest("Alice", "a@example.com", "a".repeat(72)))).isEmpty();
        assertThat(invalidFields(new RegisterRequest("Alice", "a@example.com", "a".repeat(73)))).contains("password");
        // 40 two-byte characters = 80 bytes although only 40 characters long
        assertThat(invalidFields(new RegisterRequest("Alice", "a@example.com", "é".repeat(40))))
                .contains("password");
    }

    @Test
    void passwordChangeAppliesTheSamePolicyToTheNewPassword() {
        assertThat(invalidFields(new ChangePasswordRequest("old", "short"))).contains("newPassword");
        assertThat(invalidFields(new ChangePasswordRequest("old", "a-long-enough-password"))).isEmpty();
    }
}
