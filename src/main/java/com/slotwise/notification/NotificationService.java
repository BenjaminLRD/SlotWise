package com.slotwise.notification;

import java.time.Clock;
import java.util.UUID;

import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.slotwise.common.exception.NotFoundException;
import com.slotwise.common.web.PageResponse;
import com.slotwise.notification.dto.NotificationResponse;
import com.slotwise.organization.OrganizationAccess;

/**
 * The inbox. Reading is always about the authenticated user (the user id is never a parameter); {@link #notify}
 * is the internal entry point other modules call inside their own transaction, so a notification exists if and
 * only if the event that caused it was committed.
 */
@Service
public class NotificationService {

    private static final int MAX_PAGE_SIZE = 100;

    private final NotificationRepository notifications;
    private final OrganizationAccess organizationAccess;
    private final Clock clock;

    NotificationService(NotificationRepository notifications, OrganizationAccess organizationAccess, Clock clock) {
        this.notifications = notifications;
        this.organizationAccess = organizationAccess;
        this.clock = clock;
    }

    /** Internal API: joins the caller's transaction. Not reachable from a controller. */
    @Transactional
    public void notify(UUID userId, NotificationType type, String title, String message, String link) {
        notifications.save(new Notification(userId, type, title, message, link));
    }

    @Transactional(readOnly = true)
    public PageResponse<NotificationResponse> listMine(int page, int size) {
        var result = notifications.findByUserIdOrderByCreatedAtDescIdAsc(caller(),
                PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), MAX_PAGE_SIZE)));
        return new PageResponse<>(result.getContent().stream().map(NotificationService::map).toList(),
                result.getNumber(), result.getSize(), result.getTotalElements(), result.getTotalPages());
    }

    @Transactional(readOnly = true)
    public long unreadCount() {
        return organizationAccess.currentUserId().map(notifications::countByUserIdAndReadAtIsNull).orElse(0L);
    }

    /** Marks one of the caller's notifications read. Unknown and foreign ids are both 404. Idempotent. */
    @Transactional
    public void markRead(UUID id) {
        UUID userId = caller();
        if (!notifications.existsByIdAndUserId(id, userId)) {
            throw new NotFoundException("Notification not found.");
        }
        notifications.markRead(id, userId, clock.instant());
    }

    @Transactional
    public void markAllRead() {
        notifications.markAllRead(caller(), clock.instant());
    }

    private UUID caller() {
        return organizationAccess.currentUserId().orElseThrow(() -> new AccessDeniedException("Authentication required."));
    }

    private static NotificationResponse map(Notification n) {
        return new NotificationResponse(n.getId(), n.getType(), n.getTitle(), n.getMessage(), n.getLink(),
                n.getCreatedAt(), n.getReadAt() != null);
    }
}
