package com.slotwise.reservation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.slotwise.common.exception.ConflictException;

/** The OFFERED hold: what blocks, who may become what, and when an offer can still be confirmed. */
class ReservationHoldTest {

    private static final Instant NOW = Instant.parse("2026-06-10T08:00:00Z");

    private static Reservation hold(Instant expires) {
        UUID resource = UUID.randomUUID();
        Instant start = NOW.plus(Duration.ofHours(2));
        Instant end = start.plus(Duration.ofHours(1));
        return Reservation.hold(UUID.randomUUID(), resource, UUID.randomUUID(), start, end, "waitlist:" + UUID.randomUUID(),
                RequestFingerprint.of(resource, start, end), expires);
    }

    @Test
    void confirmedAndOfferedBlockTimeButCancelledDoesNot() {
        assertThat(ReservationStatus.CONFIRMED.blocks()).isTrue();
        assertThat(ReservationStatus.OFFERED.blocks()).isTrue();
        assertThat(ReservationStatus.CANCELLED.blocks()).isFalse();
    }

    @Test
    void theTransitionTableAllowsOnlyTheDocumentedMoves() {
        assertThat(ReservationStatus.OFFERED.canTransitionTo(ReservationStatus.CONFIRMED)).isTrue();
        assertThat(ReservationStatus.OFFERED.canTransitionTo(ReservationStatus.CANCELLED)).isTrue();
        assertThat(ReservationStatus.CONFIRMED.canTransitionTo(ReservationStatus.CANCELLED)).isTrue();
        assertThat(ReservationStatus.CONFIRMED.canTransitionTo(ReservationStatus.OFFERED)).as("a booking never becomes an offer").isFalse();
        assertThat(ReservationStatus.CANCELLED.canTransitionTo(ReservationStatus.CONFIRMED)).isFalse();
        assertThat(ReservationStatus.CANCELLED.canTransitionTo(ReservationStatus.OFFERED)).isFalse();
        assertThat(ReservationStatus.CANCELLED.canTransitionTo(ReservationStatus.CANCELLED)).isFalse();
    }

    @Test
    void aHoldStartsOfferedWithItsExpiryAndIsNotConfirmed() {
        Reservation hold = hold(NOW.plusSeconds(600));
        assertThat(hold.getStatus()).isEqualTo(ReservationStatus.OFFERED);
        assertThat(hold.isOffered()).isTrue();
        assertThat(hold.isConfirmed()).isFalse();
        assertThat(hold.getOfferExpiresAt()).isEqualTo(NOW.plusSeconds(600));
    }

    @Test
    void anOfferCanBeConfirmedBeforeItExpires() {
        Reservation hold = hold(NOW.plusSeconds(600));
        hold.confirmOffer(NOW.plusSeconds(599));
        assertThat(hold.getStatus()).isEqualTo(ReservationStatus.CONFIRMED);
    }

    @Test
    void anOfferCannotBeConfirmedAtOrAfterItsExpiry() {
        Reservation atExpiry = hold(NOW.plusSeconds(600));
        assertThatThrownBy(() -> atExpiry.confirmOffer(NOW.plusSeconds(600))).isInstanceOf(ConflictException.class)
                .hasMessageContaining("expired");
        Reservation after = hold(NOW.plusSeconds(600));
        assertThatThrownBy(() -> after.confirmOffer(NOW.plusSeconds(601))).isInstanceOf(ConflictException.class);
        assertThat(after.getStatus()).as("a refused confirmation changes nothing").isEqualTo(ReservationStatus.OFFERED);
    }

    @Test
    void onlyAnOfferCanBeConfirmed() {
        Reservation hold = hold(NOW.plusSeconds(600));
        hold.confirmOffer(NOW);
        assertThatThrownBy(() -> hold.confirmOffer(NOW)).isInstanceOf(ConflictException.class);

        Reservation cancelled = hold(NOW.plusSeconds(600));
        cancelled.cancel(null, "x", NOW);
        assertThatThrownBy(() -> cancelled.confirmOffer(NOW)).isInstanceOf(ConflictException.class);
    }

    @Test
    void anOfferCanBeCancelledOnceAndThenStaysCancelled() {
        Reservation hold = hold(NOW.plusSeconds(600));
        hold.cancel(null, "Offer declined", NOW);
        assertThat(hold.getStatus()).isEqualTo(ReservationStatus.CANCELLED);
        assertThat(hold.getCancelledAt()).isEqualTo(NOW);
        assertThatThrownBy(() -> hold.cancel(null, "again", NOW)).isInstanceOf(ConflictException.class);
    }

    @Test
    void holdsUseAReservedIdempotencyKeyPrefixThatBookingsMayNotUse() {
        assertThat(ReservationHolds.KEY_PREFIX).isEqualTo("waitlist:");
        assertThatThrownBy(() -> new ReservationService(null, null, null, null, null, null, null,
                java.time.Clock.systemUTC(), java.util.List.of())
                .book(new com.slotwise.reservation.dto.BookReservationRequest(UUID.randomUUID(), "2026-06-10T10:00",
                        "2026-06-10T11:00"), "waitlist:12345678"))
                .isInstanceOf(com.slotwise.common.exception.BadRequestException.class);
    }
}
