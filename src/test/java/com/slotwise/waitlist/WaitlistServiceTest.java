package com.slotwise.waitlist;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpStatus;

import com.slotwise.common.exception.BusinessRuleException;
import com.slotwise.common.exception.ConflictException;
import com.slotwise.reservation.dto.ReservationResponse;
import com.slotwise.waitlist.WaitlistOperations.AcceptKind;
import com.slotwise.waitlist.WaitlistOperations.AcceptOutcome;
import com.slotwise.waitlist.dto.AcceptResult;
import com.slotwise.waitlist.dto.JoinWaitlistRequest;

/** How the service turns outcomes and database failures into API behaviour (no database involved). */
class WaitlistServiceTest {

    private WaitlistOperations operations;
    private WaitlistService service;
    private final UUID resourceId = UUID.randomUUID();
    private final UUID entryId = UUID.randomUUID();
    private final JoinWaitlistRequest request = new JoinWaitlistRequest("2026-06-10T10:00", "2026-06-10T11:00");

    @BeforeEach
    void setUp() {
        operations = mock(WaitlistOperations.class);
        service = new WaitlistService(operations, null, null, null, null, null);
    }

    @Test
    void aDuplicateActiveEntryRaceBecomesACleanConflictWithoutRawSql() {
        when(operations.join(any(), any())).thenThrow(new DataIntegrityViolationException("could not execute statement",
                new RuntimeException("ERROR: duplicate key value violates unique constraint \"uq_waitlist_active_request\"")));

        assertThatThrownBy(() -> service.join(resourceId, request)).isInstanceOf(ConflictException.class)
                .hasMessage("You are already waiting for exactly that time.")
                .satisfies(ex -> assertThat(ex.getMessage()).doesNotContain("uq_waitlist").doesNotContain("SQL"));
    }

    @Test
    void anExclusionViolationDuringPromotionIsAConflictToo() {
        when(operations.accept(any())).thenThrow(new DataIntegrityViolationException("x",
                new RuntimeException("conflicting key value violates exclusion constraint \"ex_reservations_no_overlap\"")));

        assertThatThrownBy(() -> service.accept(entryId)).isInstanceOf(ConflictException.class)
                .hasMessageContaining("competing request");
    }

    @Test
    void aDeadlockVictimIsARetryableConflict() {
        when(operations.decline(any())).thenThrow(new PessimisticLockingFailureException("deadlock detected"));
        assertThatThrownBy(() -> service.decline(entryId)).isInstanceOf(ConflictException.class)
                .hasMessageContaining("please retry");
    }

    @Test
    void anUnexpectedIntegrityViolationIsNotDisguisedAsAConflict() {
        DataIntegrityViolationException unexpected = new DataIntegrityViolationException("not null violation",
                new RuntimeException("null value in column \"user_id\""));
        when(operations.cancel(any())).thenThrow(unexpected);

        assertThatThrownBy(() -> service.cancel(entryId)).isSameAs(unexpected);
    }

    @Test
    void anExpiredOutcomeIs410Gone() {
        when(operations.accept(entryId)).thenReturn(new AcceptOutcome(AcceptKind.EXPIRED, null, false, null));

        assertThatThrownBy(() -> service.accept(entryId)).isInstanceOf(OfferExpiredException.class)
                .satisfies(ex -> assertThat(((OfferExpiredException) ex).status()).isEqualTo(HttpStatus.GONE));
    }

    @Test
    void anIneligibleOutcomeIs422WithTheReason() {
        when(operations.accept(entryId)).thenReturn(new AcceptOutcome(AcceptKind.INELIGIBLE, null, false, "Maintenance."));

        assertThatThrownBy(() -> service.accept(entryId)).isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("withdrawn").hasMessageContaining("Maintenance.");
    }

    @Test
    void anAcceptedOutcomeReturnsTheReservationAndReportsReplays() {
        ReservationResponse reservation = mock(ReservationResponse.class);
        when(operations.accept(entryId)).thenReturn(new AcceptOutcome(AcceptKind.ACCEPTED, reservation, true, null));

        AcceptResult result = service.accept(entryId);

        assertThat(result.reservation()).isSameAs(reservation);
        assertThat(result.replayed()).isTrue();
    }
}
