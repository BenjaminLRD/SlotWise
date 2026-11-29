package com.slotwise.resource;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.slotwise.resource.dto.CreateMaintenanceRequest;
import com.slotwise.resource.dto.CreateResourceRequest;
import com.slotwise.resource.dto.UpdateResourceRequest;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;

class ResourceRequestValidationTest {

    private static ValidatorFactory factory;
    private static Validator validator;

    @BeforeAll
    static void start() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @AfterAll
    static void stop() {
        factory.close();
    }

    private static CreateResourceRequest create(String name, String category, Integer capacity, String zone) {
        return new CreateResourceRequest(name, "desc", category, "Building A", capacity, zone);
    }

    private static <T> Set<String> invalidFields(T request) {
        return validator.validate(request).stream().map(ConstraintViolation::getPropertyPath)
                .map(Object::toString).collect(Collectors.toSet());
    }

    @Test
    void aCompleteRequestIsValid() {
        assertThat(invalidFields(create("Lab 1", "Computer lab", 30, "Europe/Berlin"))).isEmpty();
    }

    @Test
    void nameIsRequiredAndBounded() {
        assertThat(invalidFields(create("", "Lab", 5, "UTC"))).containsExactly("name");
        assertThat(invalidFields(create("   ", "Lab", 5, "UTC"))).containsExactly("name");
        assertThat(invalidFields(create(null, "Lab", 5, "UTC"))).containsExactly("name");
        assertThat(invalidFields(create("x".repeat(121), "Lab", 5, "UTC"))).containsExactly("name");
        assertThat(invalidFields(create("x".repeat(120), "Lab", 5, "UTC"))).isEmpty();
    }

    @Test
    void categoryIsRequiredAndBounded() {
        assertThat(invalidFields(create("Lab", " ", 5, "UTC"))).containsExactly("category");
        assertThat(invalidFields(create("Lab", "c".repeat(51), 5, "UTC"))).containsExactly("category");
    }

    @ParameterizedTest
    @ValueSource(ints = { 0, -1, -100, 100_001 })
    void capacityMustBeBetweenOneAndOneHundredThousand(int capacity) {
        assertThat(invalidFields(create("Lab", "Lab", capacity, "UTC"))).containsExactly("capacity");
    }

    @Test
    void capacityBoundariesAreAccepted() {
        assertThat(invalidFields(create("Lab", "Lab", 1, "UTC"))).isEmpty();
        assertThat(invalidFields(create("Lab", "Lab", 100_000, "UTC"))).isEmpty();
        assertThat(invalidFields(create("Lab", "Lab", null, "UTC"))).containsExactly("capacity");
    }

    @ParameterizedTest
    @ValueSource(strings = { "Mars/Phobos", "+02:00", "UTC+2", "CET", "EST", "Europe/Atlantis", "europe/berlin", "../etc" })
    void onlyRealIanaRegionZonesAreAccepted(String zone) {
        assertThat(invalidFields(create("Lab", "Lab", 5, zone))).containsExactly("timeZone");
    }

    @ParameterizedTest
    @ValueSource(strings = { "Europe/Berlin", "America/New_York", "Asia/Kolkata", "Australia/Lord_Howe", "UTC" })
    void realZonesAreAccepted(String zone) {
        assertThat(invalidFields(create("Lab", "Lab", 5, zone))).isEmpty();
    }

    @Test
    void zoneIsRequiredOnCreate() {
        assertThat(invalidFields(create("Lab", "Lab", 5, null))).containsExactly("timeZone");
        assertThat(invalidFields(create("Lab", "Lab", 5, ""))).contains("timeZone");
    }

    @Test
    void updateRequestsArePartialButStillValidatedWhenPresent() {
        assertThat(invalidFields(new UpdateResourceRequest(null, null, null, null, null, null))).isEmpty();
        assertThat(invalidFields(new UpdateResourceRequest(" ", null, null, null, null, null))).containsExactly("name");
        assertThat(invalidFields(new UpdateResourceRequest(null, null, null, null, 0, null))).containsExactly("capacity");
        assertThat(invalidFields(new UpdateResourceRequest(null, null, null, null, null, "Nowhere/Land")))
                .containsExactly("timeZone");
    }

    @Test
    void maintenanceRequestsNeedStartEndAndReason() {
        assertThat(invalidFields(new CreateMaintenanceRequest("2026-06-10T10:00", "2026-06-10T11:00", "Painting"))).isEmpty();
        assertThat(invalidFields(new CreateMaintenanceRequest("", "", " "))).containsExactlyInAnyOrder("start", "end", "reason");
    }
}
