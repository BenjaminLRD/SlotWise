package com.slotwise.reservation;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Booking rules of one resource. A resource that was never configured uses {@link #DEFAULTS}, the single place
 * where default business values live.
 */
@Entity
@Table(name = "reservation_policies")
public class ReservationPolicy {

    /** The values and their meaning, independent of persistence. All durations are in minutes. */
    public record Rules(int minDurationMinutes, int maxDurationMinutes, int slotMinutes, int maxAdvanceDays,
            int minNoticeMinutes, int cancellationCutoffMinutes, int maxActivePerUser) {
    }

    /** Applied to resources without a configured policy. */
    public static final Rules DEFAULTS = new Rules(30, 240, 30, 30, 15, 60, 3);

    @Id
    @Column(name = "resource_id", nullable = false, updatable = false)
    private UUID resourceId;

    @Column(name = "min_duration_minutes", nullable = false)
    private int minDurationMinutes;

    @Column(name = "max_duration_minutes", nullable = false)
    private int maxDurationMinutes;

    @Column(name = "slot_minutes", nullable = false)
    private int slotMinutes;

    @Column(name = "max_advance_days", nullable = false)
    private int maxAdvanceDays;

    @Column(name = "min_notice_minutes", nullable = false)
    private int minNoticeMinutes;

    @Column(name = "cancellation_cutoff_minutes", nullable = false)
    private int cancellationCutoffMinutes;

    @Column(name = "max_active_per_user", nullable = false)
    private int maxActivePerUser;

    @Column(name = "updated_by")
    private UUID updatedBy;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected ReservationPolicy() {
    }

    public ReservationPolicy(UUID resourceId, Rules rules, UUID updatedBy) {
        this.resourceId = resourceId;
        apply(rules, updatedBy);
    }

    public void apply(Rules rules, UUID updatedBy) {
        this.minDurationMinutes = rules.minDurationMinutes();
        this.maxDurationMinutes = rules.maxDurationMinutes();
        this.slotMinutes = rules.slotMinutes();
        this.maxAdvanceDays = rules.maxAdvanceDays();
        this.minNoticeMinutes = rules.minNoticeMinutes();
        this.cancellationCutoffMinutes = rules.cancellationCutoffMinutes();
        this.maxActivePerUser = rules.maxActivePerUser();
        this.updatedBy = updatedBy;
    }

    public Rules rules() {
        return new Rules(minDurationMinutes, maxDurationMinutes, slotMinutes, maxAdvanceDays, minNoticeMinutes,
                cancellationCutoffMinutes, maxActivePerUser);
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
