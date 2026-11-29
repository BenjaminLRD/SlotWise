package com.slotwise.waitlist;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.UpdateTimestamp;

import com.slotwise.common.exception.ConflictException;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * A request to be offered one exact interval {@code [startsAt, endsAt)} of one resource. All state changes go
 * through the methods below, which enforce {@link WaitlistStatus#canTransitionTo}; the database re-checks the
 * shape of every state (see {@code ck_waitlist_state}).
 */
@Entity
@Table(name = "waitlist_entries")
public class WaitlistEntry {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "organization_id", nullable = false, updatable = false)
    private UUID organizationId;

    @Column(name = "resource_id", nullable = false, updatable = false)
    private UUID resourceId;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "starts_at", nullable = false, updatable = false)
    private Instant startsAt;

    @Column(name = "ends_at", nullable = false, updatable = false)
    private Instant endsAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private WaitlistStatus status = WaitlistStatus.WAITING;

    @Column(name = "offered_at")
    private Instant offeredAt;

    @Column(name = "offer_expires_at")
    private Instant offerExpiresAt;

    @Column(name = "reservation_id")
    private UUID reservationId;

    @Column(name = "closed_at")
    private Instant closedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "close_reason", length = 40)
    private CloseReason closeReason;

    @Column(name = "close_detail", length = 300)
    private String closeDetail;

    /** Assigned by the application under the resource lock so that queue order is strictly monotonic. */
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected WaitlistEntry() {
    }

    public WaitlistEntry(UUID organizationId, UUID resourceId, UUID userId, Instant startsAt, Instant endsAt,
            Instant createdAt) {
        this.organizationId = organizationId;
        this.resourceId = resourceId;
        this.userId = userId;
        this.startsAt = startsAt;
        this.endsAt = endsAt;
        this.createdAt = createdAt;
    }

    /** WAITING to OFFERED: a hold reservation now exists and expires at {@code expiresAt}. */
    public void offer(UUID holdReservationId, Instant now, Instant expiresAt) {
        require(WaitlistStatus.OFFERED);
        this.status = WaitlistStatus.OFFERED;
        this.reservationId = holdReservationId;
        this.offeredAt = now;
        this.offerExpiresAt = expiresAt;
    }

    /** OFFERED to BOOKED: the hold was confirmed. */
    public void book(Instant now) {
        require(WaitlistStatus.BOOKED);
        this.status = WaitlistStatus.BOOKED;
        this.closedAt = now;
        this.closeReason = CloseReason.ACCEPTED;
    }

    /** To a terminal status other than BOOKED (CANCELLED, EXPIRED or INELIGIBLE). */
    public void close(WaitlistStatus terminal, CloseReason reason, String detail, Instant now) {
        if (terminal == WaitlistStatus.BOOKED || terminal.isActive()) {
            throw new IllegalArgumentException("Not a closing status: " + terminal);
        }
        require(terminal);
        this.status = terminal;
        this.closedAt = now;
        this.closeReason = reason;
        this.closeDetail = detail == null ? null : detail.length() <= 300 ? detail : detail.substring(0, 297) + "...";
    }

    private void require(WaitlistStatus target) {
        if (!status.canTransitionTo(target)) {
            throw new ConflictException("A waitlist entry that is " + status.name().toLowerCase() + " cannot become "
                    + target.name().toLowerCase() + ".");
        }
    }

    public UUID getId() {
        return id;
    }

    public UUID getOrganizationId() {
        return organizationId;
    }

    public UUID getResourceId() {
        return resourceId;
    }

    public UUID getUserId() {
        return userId;
    }

    public Instant getStartsAt() {
        return startsAt;
    }

    public Instant getEndsAt() {
        return endsAt;
    }

    public WaitlistStatus getStatus() {
        return status;
    }

    public Instant getOfferedAt() {
        return offeredAt;
    }

    public Instant getOfferExpiresAt() {
        return offerExpiresAt;
    }

    public UUID getReservationId() {
        return reservationId;
    }

    public Instant getClosedAt() {
        return closedAt;
    }

    public CloseReason getCloseReason() {
        return closeReason;
    }

    public String getCloseDetail() {
        return closeDetail;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
