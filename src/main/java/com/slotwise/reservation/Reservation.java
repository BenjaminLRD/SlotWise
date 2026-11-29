package com.slotwise.reservation;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.CreationTimestamp;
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
 * A user's exclusive hold on one resource for {@code [startsAt, endsAt)}. The organization is stored for tenant
 * scoping and is guaranteed by a composite foreign key to be the resource's own organization.
 */
@Entity
@Table(name = "reservations")
public class Reservation {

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
    private ReservationStatus status = ReservationStatus.CONFIRMED;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    @Column(name = "cancelled_by")
    private UUID cancelledBy;

    @Column(name = "cancellation_reason", length = 500)
    private String cancellationReason;

    @Column(name = "offer_expires_at")
    private Instant offerExpiresAt;

    @Column(name = "idempotency_key", nullable = false, updatable = false, length = 100)
    private String idempotencyKey;

    @Column(name = "request_fingerprint", nullable = false, updatable = false, length = 64)
    private String requestFingerprint;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Reservation() {
    }

    public Reservation(UUID organizationId, UUID resourceId, UUID userId, Instant startsAt, Instant endsAt,
            String idempotencyKey, String requestFingerprint) {
        this.organizationId = organizationId;
        this.resourceId = resourceId;
        this.userId = userId;
        this.startsAt = startsAt;
        this.endsAt = endsAt;
        this.idempotencyKey = idempotencyKey;
        this.requestFingerprint = requestFingerprint;
    }

    /** A temporary waitlist hold: blocks the interval until {@code expiresAt} unless accepted. */
    public static Reservation hold(UUID organizationId, UUID resourceId, UUID userId, Instant startsAt, Instant endsAt,
            String idempotencyKey, String requestFingerprint, Instant expiresAt) {
        Reservation hold = new Reservation(organizationId, resourceId, userId, startsAt, endsAt, idempotencyKey,
                requestFingerprint);
        hold.status = ReservationStatus.OFFERED;
        hold.offerExpiresAt = expiresAt;
        return hold;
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

    public ReservationStatus getStatus() {
        return status;
    }

    public Instant getCancelledAt() {
        return cancelledAt;
    }

    public UUID getCancelledBy() {
        return cancelledBy;
    }

    public String getCancellationReason() {
        return cancellationReason;
    }

    public String getRequestFingerprint() {
        return requestFingerprint;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getOfferExpiresAt() {
        return offerExpiresAt;
    }

    public boolean isOffered() {
        return status == ReservationStatus.OFFERED;
    }

    /** OFFERED to CONFIRMED, only while the offer is still valid at {@code now}. */
    public void confirmOffer(Instant now) {
        if (!status.canTransitionTo(ReservationStatus.CONFIRMED)) {
            throw new ConflictException("The reservation is not a pending offer.");
        }
        if (offerExpiresAt == null || !now.isBefore(offerExpiresAt)) {
            throw new ConflictException("The offer has expired.");
        }
        this.status = ReservationStatus.CONFIRMED;
    }

    public boolean isConfirmed() {
        return status == ReservationStatus.CONFIRMED;
    }

    /** CONFIRMED to CANCELLED; any other transition is refused. */
    public void cancel(UUID by, String reason, Instant when) {
        if (!status.canTransitionTo(ReservationStatus.CANCELLED)) {
            throw new ConflictException("The reservation is already " + status.name().toLowerCase() + ".");
        }
        this.status = ReservationStatus.CANCELLED;
        this.cancelledAt = when;
        this.cancelledBy = by;
        this.cancellationReason = reason;
    }
}
