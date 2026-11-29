package com.slotwise.reservation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

import com.slotwise.common.exception.BadRequestException;
import com.slotwise.common.exception.ConflictException;
import com.slotwise.reservation.dto.BookReservationRequest;
import com.slotwise.reservation.dto.BookingResult;

/** Translation of database failures at the transaction boundary, and idempotency-key validation. */
class ReservationServiceTest {

    private BookingTransaction booking;
    private ReservationService service;
    private final UUID resourceId = UUID.randomUUID();
    private final BookReservationRequest request = new BookReservationRequest(resourceId, "2026-06-10T10:00", "2026-06-10T11:00");

    @BeforeEach
    void setUp() {
        booking = mock(BookingTransaction.class);
        service = new ReservationService(booking, null, null, null, null, null, null, Clock.systemUTC(), java.util.List.of());
    }

    @Test
    void anExclusionConstraintViolationBecomesACleanConflictWithoutRawSql() {
        when(booking.execute(any(), any(), any())).thenThrow(new DataIntegrityViolationException(
                "could not execute statement", new RuntimeException(
                        "ERROR: conflicting key value violates exclusion constraint \"ex_reservations_no_overlap\" Detail: Key (...)")));

        assertThatThrownBy(() -> service.book(request, "key-0000001")).isInstanceOf(ConflictException.class)
                .hasMessageNotContaining("ex_reservations").hasMessageNotContaining("ERROR");
        verify(booking, never()).replayAfterRace(any(), any(), any());
    }

    @Test
    void anIdempotencyKeyRaceIsResolvedInAFreshTransaction() {
        BookingResult winner = new BookingResult(null, true);
        when(booking.execute(any(), any(), any())).thenThrow(new DataIntegrityViolationException("x",
                new RuntimeException("ERROR: duplicate key value violates unique constraint \"uq_reservations_user_idempotency\"")));
        when(booking.replayAfterRace(resourceId, request, "key-0000001")).thenReturn(winner);

        assertThat(service.book(request, "key-0000001")).isSameAs(winner);
    }

    @Test
    void aDeadlockVictimIsTold409ToRetryNotA500() {
        when(booking.execute(any(), any(), any())).thenThrow(new org.springframework.dao.CannotAcquireLockException("deadlock detected"));

        assertThatThrownBy(() -> service.book(request, "key-0000001")).isInstanceOf(ConflictException.class)
                .hasMessageContaining("retry");
    }

    @Test
    void unrelatedIntegrityErrorsAreNotSwallowed() {
        DataIntegrityViolationException other = new DataIntegrityViolationException("something else");
        when(booking.execute(any(), any(), any())).thenThrow(other);

        assertThatThrownBy(() -> service.book(request, "key-0000001")).isSameAs(other);
    }

    @Test
    void theKeyMustBeVisibleAsciiOfSensibleLength() {
        for (String bad : new String[] { null, "", "short", "has space in it", "x".repeat(101), "umlaut-ä-key-1" }) {
            assertThatThrownBy(() -> service.book(request, bad)).isInstanceOf(BadRequestException.class);
        }
        verify(booking, never()).execute(any(), any(), any());
    }
}
