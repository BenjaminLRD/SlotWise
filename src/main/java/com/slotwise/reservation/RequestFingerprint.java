package com.slotwise.reservation;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;

/**
 * SHA-256 of what a booking request <em>means</em>: resource and the exact start and end instants. Two requests
 * that name the same moments, whether written as local times or with offsets, have the same fingerprint, while
 * any change of resource or moment changes it. The user is not part of it because keys are scoped to the user
 * by the database.
 */
public final class RequestFingerprint {

    private RequestFingerprint() {
    }

    public static String of(UUID resourceId, Instant start, Instant end) {
        String canonical = "reservation|" + resourceId + "|" + start + "|" + end;
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is always available", ex);
        }
    }
}
