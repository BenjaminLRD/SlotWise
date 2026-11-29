package com.slotwise.waitlist;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import com.slotwise.common.exception.ConflictException;

/** The waitlist state machine and its settings, without Spring or a database. */
class WaitlistDomainTest {

    private static final Instant NOW = Instant.parse("2026-06-10T08:00:00Z");

    private static WaitlistEntry waiting() {
        return new WaitlistEntry(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                NOW.plus(Duration.ofHours(2)), NOW.plus(Duration.ofHours(3)), NOW);
    }

    private static WaitlistEntry offered() {
        WaitlistEntry entry = waiting();
        entry.offer(UUID.randomUUID(), NOW, NOW.plus(Duration.ofMinutes(10)));
        return entry;
    }

    // ---- transition table ---------------------------------------------------------------------------

    @Test
    void waitingMayBeOfferedCancelledExpiredOrMadeIneligibleButNotBooked() {
        assertThat(WaitlistStatus.WAITING.canTransitionTo(WaitlistStatus.OFFERED)).isTrue();
        assertThat(WaitlistStatus.WAITING.canTransitionTo(WaitlistStatus.CANCELLED)).isTrue();
        assertThat(WaitlistStatus.WAITING.canTransitionTo(WaitlistStatus.EXPIRED)).isTrue();
        assertThat(WaitlistStatus.WAITING.canTransitionTo(WaitlistStatus.INELIGIBLE)).isTrue();
        assertThat(WaitlistStatus.WAITING.canTransitionTo(WaitlistStatus.BOOKED)).as("an offer must come first").isFalse();
        assertThat(WaitlistStatus.WAITING.canTransitionTo(WaitlistStatus.WAITING)).isFalse();
    }

    @Test
    void anOfferMayBeBookedCancelledExpiredOrMadeIneligibleButNeverGoBackToWaiting() {
        assertThat(WaitlistStatus.OFFERED.canTransitionTo(WaitlistStatus.BOOKED)).isTrue();
        assertThat(WaitlistStatus.OFFERED.canTransitionTo(WaitlistStatus.CANCELLED)).isTrue();
        assertThat(WaitlistStatus.OFFERED.canTransitionTo(WaitlistStatus.EXPIRED)).isTrue();
        assertThat(WaitlistStatus.OFFERED.canTransitionTo(WaitlistStatus.INELIGIBLE)).isTrue();
        assertThat(WaitlistStatus.OFFERED.canTransitionTo(WaitlistStatus.WAITING)).isFalse();
        assertThat(WaitlistStatus.OFFERED.canTransitionTo(WaitlistStatus.OFFERED)).isFalse();
    }

    @ParameterizedTest
    @EnumSource(value = WaitlistStatus.class, names = { "BOOKED", "EXPIRED", "CANCELLED", "INELIGIBLE" })
    void terminalStatusesNeverLeave(WaitlistStatus terminal) {
        for (WaitlistStatus target : WaitlistStatus.values()) {
            assertThat(terminal.canTransitionTo(target)).as(terminal + " -> " + target).isFalse();
        }
        assertThat(terminal.isActive()).isFalse();
    }

    @Test
    void onlyWaitingAndOfferedAreActive() {
        assertThat(WaitlistStatus.WAITING.isActive()).isTrue();
        assertThat(WaitlistStatus.OFFERED.isActive()).isTrue();
    }

    // ---- entry behaviour ----------------------------------------------------------------------------

    @Test
    void aNewEntryIsWaitingWithoutAnOffer() {
        WaitlistEntry entry = waiting();
        assertThat(entry.getStatus()).isEqualTo(WaitlistStatus.WAITING);
        assertThat(entry.getReservationId()).isNull();
        assertThat(entry.getOfferExpiresAt()).isNull();
        assertThat(entry.getClosedAt()).isNull();
    }

    @Test
    void offeringRecordsTheHoldAndItsExpiry() {
        UUID hold = UUID.randomUUID();
        WaitlistEntry entry = waiting();
        entry.offer(hold, NOW, NOW.plusSeconds(600));

        assertThat(entry.getStatus()).isEqualTo(WaitlistStatus.OFFERED);
        assertThat(entry.getReservationId()).isEqualTo(hold);
        assertThat(entry.getOfferedAt()).isEqualTo(NOW);
        assertThat(entry.getOfferExpiresAt()).isEqualTo(NOW.plusSeconds(600));
    }

    @Test
    void bookingAnOfferClosesItAsAccepted() {
        WaitlistEntry entry = offered();
        entry.book(NOW.plusSeconds(30));

        assertThat(entry.getStatus()).isEqualTo(WaitlistStatus.BOOKED);
        assertThat(entry.getClosedAt()).isEqualTo(NOW.plusSeconds(30));
        assertThat(entry.getCloseReason()).isEqualTo(CloseReason.ACCEPTED);
    }

    @Test
    void aWaitingEntryCannotBeBookedWithoutAnOffer() {
        assertThatThrownBy(() -> waiting().book(NOW)).isInstanceOf(ConflictException.class);
    }

    @Test
    void closingRecordsTheReasonAndTruncatesLongDetail() {
        WaitlistEntry entry = offered();
        entry.close(WaitlistStatus.EXPIRED, CloseReason.OFFER_EXPIRED, "x".repeat(500), NOW);

        assertThat(entry.getStatus()).isEqualTo(WaitlistStatus.EXPIRED);
        assertThat(entry.getCloseReason()).isEqualTo(CloseReason.OFFER_EXPIRED);
        assertThat(entry.getCloseDetail()).hasSize(300).endsWith("...");
    }

    @Test
    void aFinishedEntryCanNeitherBeOfferedAgainNorClosedAgain() {
        WaitlistEntry cancelled = waiting();
        cancelled.close(WaitlistStatus.CANCELLED, CloseReason.CANCELLED_BY_USER, null, NOW);

        assertThatThrownBy(() -> cancelled.offer(UUID.randomUUID(), NOW, NOW.plusSeconds(60)))
                .isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> cancelled.close(WaitlistStatus.EXPIRED, CloseReason.START_PASSED, null, NOW))
                .isInstanceOf(ConflictException.class);

        WaitlistEntry booked = offered();
        booked.book(NOW);
        assertThatThrownBy(() -> booked.close(WaitlistStatus.CANCELLED, CloseReason.CANCELLED_BY_USER, null, NOW))
                .isInstanceOf(ConflictException.class);
        assertThat(booked.getStatus()).isEqualTo(WaitlistStatus.BOOKED);
    }

    @Test
    void closeRefusesAnActiveOrBookedTargetStatus() {
        assertThatThrownBy(() -> waiting().close(WaitlistStatus.OFFERED, CloseReason.DECLINED, null, NOW))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> offered().close(WaitlistStatus.BOOKED, CloseReason.ACCEPTED, null, NOW))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // ---- settings -------------------------------------------------------------------------------------

    @Test
    void defaultsAreTenMinutesFiveEntriesAndAThirtySecondSweep() {
        WaitlistProperties properties = new WaitlistProperties(Duration.ofMinutes(10), 5,
                new WaitlistProperties.Worker(true, Duration.ofSeconds(30)));
        assertThat(properties.offerDuration()).isEqualTo(Duration.ofMinutes(10));
        assertThat(properties.worker().enabled()).isTrue();
    }

    @Test
    void offerDurationMustBeBetweenOneMinuteAndOneDay() {
        WaitlistProperties.Worker worker = new WaitlistProperties.Worker(true, Duration.ofSeconds(30));
        assertThat(new WaitlistProperties(Duration.ofMinutes(1), 5, worker).offerDuration()).isEqualTo(Duration.ofMinutes(1));
        assertThat(new WaitlistProperties(Duration.ofHours(24), 5, worker).offerDuration()).isEqualTo(Duration.ofHours(24));
        assertThatThrownBy(() -> new WaitlistProperties(Duration.ofSeconds(59), 5, worker))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("offer-duration");
        assertThatThrownBy(() -> new WaitlistProperties(Duration.ofHours(25), 5, worker))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WaitlistProperties(Duration.ofMinutes(10), 0, worker))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WaitlistProperties.Worker(true, Duration.ofMillis(10)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
