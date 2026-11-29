package com.slotwise.resource;

import java.time.ZoneId;
import java.util.Set;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;

/**
 * Accepts only ids known to the JDK's tz database and that name a region ({@code Area/City}) or UTC.
 * A fixed offset has no daylight-saving rules and would silently misplace schedules, so it is refused.
 * {@code null} is valid here; combine with {@code @NotBlank} where the value is mandatory.
 */
public class ValidTimeZoneValidator implements ConstraintValidator<ValidTimeZone, String> {

    private static final Set<String> KNOWN = ZoneId.getAvailableZoneIds();

    public static boolean isValid(String id) {
        return id != null && KNOWN.contains(id) && (id.contains("/") || id.equals("UTC"));
    }

    @Override
    public boolean isValid(String value, ConstraintValidatorContext context) {
        return value == null || isValid(value);
    }
}
