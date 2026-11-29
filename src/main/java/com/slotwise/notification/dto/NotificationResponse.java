package com.slotwise.notification.dto;

import java.time.Instant;
import java.util.UUID;

import com.slotwise.notification.NotificationType;

/** {@code link} is an application-relative path (for example {@code /waitlist/{id}}). */
public record NotificationResponse(UUID id, NotificationType type, String title, String message, String link,
        Instant createdAt, boolean read) {
}
