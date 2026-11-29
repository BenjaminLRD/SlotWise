package com.slotwise.identity.dto;

import java.time.Instant;
import java.util.UUID;

import com.slotwise.identity.User;
import com.slotwise.identity.UserStatus;

/** Public view of an account. Intentionally has no password or hash field. */
public record UserResponse(UUID id, String fullName, String email, UserStatus status, Instant createdAt,
        Instant updatedAt) {

    public static UserResponse from(User user) {
        return new UserResponse(user.getId(), user.getFullName(), user.getEmail(), user.getStatus(),
                user.getCreatedAt(), user.getUpdatedAt());
    }
}
