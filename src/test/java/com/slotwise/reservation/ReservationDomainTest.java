package com.slotwise.reservation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.slotwise.common.exception.BusinessRuleException;
import com.slotwise.common.exception.ConflictException;
import com.slotwise.reservation.ReservationPolicy.Rules;

class ReservationDomainTest {

    private static Reservation reservation() {
        return new Reservation(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                Instant.parse("2026-06-10T10:00:00Z"), Instant.parse("2026-06-10T11:00:00Z"), "key-12345", "f".repeat(64));
    }

    @Test
    void theOnlyStatusTransitionIsConfirmedToCancelled() {
        assertThat(ReservationStatus.CONFIRMED.canTransitionTo(ReservationStatus.CANCELLED)).isTrue();
        assertThat(ReservationStatus.CANCELLED.canTransitionTo(ReservationStatus.CONFIRMED)).isFalse();
        assertThat(ReservationStatus.CANCELLED.canTransitionTo(ReservationStatus.CANCELLED)).isFalse();
        assertThat(ReservationStatus.CONFIRMED.canTransitionTo(ReservationStatus.CONFIRMED)).isFalse();
    }

    @Test
    void cancellingRecordsWhoWhenAndWhy() {
        Reservation reservation = reservation();
        UUID by = UUID.randomUUID();
        Instant when = Instant.parse("2026-06-09T10:00:00Z");

        reservation.cancel(by, "Plans changed", when);

        assertThat(reservation.getStatus()).isEqualTo(ReservationStatus.CANCELLED);
        assertThat(reservation.isConfirmed()).isFalse();
        assertThat(reservation.getCancelledBy()).isEqualTo(by);
        assertThat(reservation.getCancelledAt()).isEqualTo(when);
        assertThat(reservation.getCancellationReason()).isEqualTo("Plans changed");
    }

    @Test
    void aCancelledReservationCannotBeCancelledAgain() {
        Reservation reservation = reservation();
        reservation.cancel(UUID.randomUUID(), null, Instant.now());

        assertThatThrownBy(() -> reservation.cancel(UUID.randomUUID(), "again", Instant.now()))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void fingerprintsDependOnResourceAndExactInstantsOnly() {
        UUID resource = UUID.randomUUID();
        Instant start = Instant.parse("2026-06-10T10:00:00Z");
        Instant end = Instant.parse("2026-06-10T11:00:00Z");

        String base = RequestFingerprint.of(resource, start, end);

        assertThat(base).hasSize(64).matches("[0-9a-f]{64}");
        assertThat(RequestFingerprint.of(resource, start, end)).isEqualTo(base);
        // the same moment written with another offset is the same instant, hence the same fingerprint
        assertThat(RequestFingerprint.of(resource, Instant.parse("2026-06-10T12:00:00+02:00"), end)).isEqualTo(base);
        assertThat(RequestFingerprint.of(UUID.randomUUID(), start, end)).isNotEqualTo(base);
        assertThat(RequestFingerprint.of(resource, start.plusSeconds(1800), end)).isNotEqualTo(base);
        assertThat(RequestFingerprint.of(resource, start, end.plusSeconds(1800))).isNotEqualTo(base);
    }

    @Test
    void policyCrossFieldRulesAreValidated() {
        ReservationPolicyService.validate(new Rules(30, 240, 30, 30, 0, 60, 3));
        assertThatThrownBy(() -> ReservationPolicyService.validate(new Rules(120, 60, 30, 30, 0, 60, 3)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("minimum");
        assertThatThrownBy(() -> ReservationPolicyService.validate(new Rules(45, 240, 30, 30, 0, 60, 3)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("multiples");
    }

    @Test
    void defaultsAreInternallyConsistent() {
        ReservationPolicyService.validate(ReservationPolicy.DEFAULTS);
    }
}
