package com.slotwise.waitlist;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.UUID;

import org.junit.jupiter.api.Test;

/** The offer-and-accept lifecycle against real PostgreSQL: who gets offered what, and in which order. */
class WaitlistPromotionIT extends WaitlistIntegrationTest {

    private final String START = at(5, "10:00");
    private final String END = at(5, "11:00");

    @Test
    void cancellingAReservationOffersTheTimeToTheEarliestWaiter() throws Exception {
        UUID[] ids = occupiedByAliceWithBobAndCarolWaiting(START, END);

        cancelReservation(alice, ids[0]).andExpect(status().isOk());

        assertThat(entryStatus(ids[1])).isEqualTo("OFFERED");
        assertThat(entryStatus(ids[2])).isEqualTo("WAITING");
        UUID hold = holdOf(ids[1]);
        assertThat(reservationStatus(hold)).isEqualTo("OFFERED");
        assertThat(count("select count(*) from reservations where user_id = ? and status = 'OFFERED'", bobId)).isEqualTo(1);
        assertThat(notifications(bobId, "WAITLIST_OFFER")).isEqualTo(1);
        assertThat(notifications(carolId, "WAITLIST_OFFER")).isZero();
    }

    @Test
    void theOfferedUserSeesTheOfferWithItsExpiry() throws Exception {
        UUID[] ids = occupiedByAliceWithBobAndCarolWaiting(START, END);
        cancelReservation(alice, ids[0]).andExpect(status().isOk());

        getAs(bob, "/api/v1/waitlist/" + ids[1]).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("OFFERED"))
                .andExpect(jsonPath("$.offerExpiresAt").isNotEmpty())
                .andExpect(jsonPath("$.canAccept").value(true))
                .andExpect(jsonPath("$.canDecline").value(true))
                .andExpect(jsonPath("$.queuePosition").doesNotExist());
        getAs(carol, "/api/v1/waitlist/" + ids[2]).andExpect(jsonPath("$.status").value("WAITING"))
                .andExpect(jsonPath("$.queuePosition").value(1))
                .andExpect(jsonPath("$.canAccept").value(false));
    }

    @Test
    void anOfferBlocksOrdinaryBookingsOfTheSameTime() throws Exception {
        UUID[] ids = occupiedByAliceWithBobAndCarolWaiting(START, END);
        cancelReservation(alice, ids[0]).andExpect(status().isOk());

        // The admin and any other user are refused while the hold exists, even for a partial overlap.
        book(admin, resourceId, START, END, UUID.randomUUID().toString()).andExpect(status().isConflict());
        book(admin, resourceId, at(5, "10:30"), at(5, "11:30"), UUID.randomUUID().toString())
                .andExpect(status().isConflict());
        // Adjacent time is still free.
        book(admin, resourceId, END, at(5, "12:00"), UUID.randomUUID().toString()).andExpect(status().isCreated());
        assertThat(overlappingBlockingPairs()).isZero();
    }

    @Test
    void acceptingTurnsTheHoldIntoAConfirmedReservation() throws Exception {
        UUID[] ids = occupiedByAliceWithBobAndCarolWaiting(START, END);
        cancelReservation(alice, ids[0]).andExpect(status().isOk());
        UUID hold = holdOf(ids[1]);

        accept(bob, ids[1]).andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(hold.toString()))
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.canCancel").value(true));

        assertThat(entryStatus(ids[1])).isEqualTo("BOOKED");
        assertThat(reservationStatus(hold)).isEqualTo("CONFIRMED");
        assertThat(confirmedCount(resourceId)).isEqualTo(1);
        // A confirmed reservation is an ordinary one: it appears in history and is cancellable as such.
        getAs(bob, "/api/v1/reservations/me?view=UPCOMING").andExpect(jsonPath("$.totalElements").value(1));
    }

    @Test
    void acceptingTwiceReturnsTheSameReservationWithoutCreatingAnother() throws Exception {
        UUID[] ids = occupiedByAliceWithBobAndCarolWaiting(START, END);
        cancelReservation(alice, ids[0]).andExpect(status().isOk());
        UUID hold = holdOf(ids[1]);

        accept(bob, ids[1]).andExpect(status().isOk());
        accept(bob, ids[1]).andExpect(status().isOk()).andExpect(jsonPath("$.id").value(hold.toString()))
                .andExpect(jsonPath("$.status").value("CONFIRMED"));

        assertThat(count("select count(*) from reservations where user_id = ?", bobId)).isEqualTo(1);
    }

    @Test
    void decliningReleasesTheTimeToTheNextWaiterAndRepeatsAreHarmless() throws Exception {
        UUID[] ids = occupiedByAliceWithBobAndCarolWaiting(START, END);
        cancelReservation(alice, ids[0]).andExpect(status().isOk());
        UUID bobHold = holdOf(ids[1]);

        decline(bob, ids[1]).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.closeReason").value("DECLINED"));
        decline(bob, ids[1]).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));

        assertThat(reservationStatus(bobHold)).isEqualTo("CANCELLED");
        assertThat(entryStatus(ids[2])).isEqualTo("OFFERED");
        assertThat(notifications(carolId, "WAITLIST_OFFER")).isEqualTo(1);
        assertThat(overlappingBlockingPairs()).isZero();
    }

    @Test
    void anExpiredOfferIsReleasedByTheWorkerAndTheNextWaiterIsOffered() throws Exception {
        UUID[] ids = occupiedByAliceWithBobAndCarolWaiting(START, END);
        cancelReservation(alice, ids[0]).andExpect(status().isOk());
        UUID bobHold = holdOf(ids[1]);
        expireOffer(ids[1]);

        worker.runOnce();

        assertThat(entryStatus(ids[1])).isEqualTo("EXPIRED");
        assertThat(reservationStatus(bobHold)).isEqualTo("CANCELLED");
        assertThat(entryStatus(ids[2])).isEqualTo("OFFERED");
        assertThat(notifications(bobId, "WAITLIST_OFFER_EXPIRED")).isEqualTo(1);
        assertThat(overlappingBlockingPairs()).isZero();
    }

    @Test
    void theWorkerIsSafeToRunAgainAndAgain() throws Exception {
        UUID[] ids = occupiedByAliceWithBobAndCarolWaiting(START, END);
        cancelReservation(alice, ids[0]).andExpect(status().isOk());
        expireOffer(ids[1]);

        worker.runOnce();
        worker.runOnce();
        worker.runOnce();

        assertThat(entryStatus(ids[1])).isEqualTo("EXPIRED");
        assertThat(entryStatus(ids[2])).isEqualTo("OFFERED");
        assertThat(count("select count(*) from reservations where status = 'OFFERED'")).isEqualTo(1);
        assertThat(notifications(bobId, "WAITLIST_OFFER_EXPIRED")).isEqualTo(1);
        assertThat(notifications(carolId, "WAITLIST_OFFER")).isEqualTo(1);
    }

    @Test
    void anExpiredOfferCannotBeAcceptedAndIsReleasedOnTheSpot() throws Exception {
        UUID[] ids = occupiedByAliceWithBobAndCarolWaiting(START, END);
        cancelReservation(alice, ids[0]).andExpect(status().isOk());
        UUID bobHold = holdOf(ids[1]);
        expireOffer(ids[1]);

        accept(bob, ids[1]).andExpect(status().isGone());

        assertThat(entryStatus(ids[1])).isEqualTo("EXPIRED");
        assertThat(reservationStatus(bobHold)).isEqualTo("CANCELLED");
        assertThat(entryStatus(ids[2])).isEqualTo("OFFERED"); // the time moved on at once
        accept(bob, ids[1]).andExpect(status().isGone()); // repeating stays a clean 410
    }

    @Test
    void anExpiredHoldNoLongerBlocksBookingsAndTheQueueGoesFirst() throws Exception {
        UUID aliceReservation = bookOk(alice, resourceId, START, END);
        UUID bobEntry = joinOk(bob, START, END);
        cancelReservation(alice, aliceReservation).andExpect(status().isOk());
        expireOffer(bobEntry);
        // Nobody waits behind Bob, so once his offer is released the time is free for an ordinary booking.
        book(carol, resourceId, START, END, UUID.randomUUID().toString()).andExpect(status().isCreated());

        assertThat(entryStatus(bobEntry)).isEqualTo("EXPIRED");
        assertThat(overlappingBlockingPairs()).isZero();
    }

    @Test
    void waitersGoBeforeANewBookingWhenAnExpiredHoldIsReleased() throws Exception {
        UUID[] ids = occupiedByAliceWithBobAndCarolWaiting(START, END);
        cancelReservation(alice, ids[0]).andExpect(status().isOk());
        expireOffer(ids[1]);

        // The admin tries to grab the time the moment Bob's offer runs out: Carol, who waited, gets it first.
        book(admin, resourceId, START, END, UUID.randomUUID().toString()).andExpect(status().isConflict());

        assertThat(entryStatus(ids[2])).isEqualTo("OFFERED");
        assertThat(confirmedCount(resourceId)).isZero();
    }

    // ---- queue policy -----------------------------------------------------------------------------------

    @Test
    void aWaiterWhoBecameIneligibleIsClosedAndDoesNotBlockTheQueue() throws Exception {
        UUID[] ids = occupiedByAliceWithBobAndCarolWaiting(START, END);
        // Bob loses access to the organization while he waits.
        setMembership(orgId, bobId, com.slotwise.organization.Role.USER,
                com.slotwise.organization.MembershipStatus.INACTIVE);

        cancelReservation(alice, ids[0]).andExpect(status().isOk());

        assertThat(entryStatus(ids[1])).isEqualTo("INELIGIBLE");
        assertThat(waitlistRepository.findById(ids[1]).orElseThrow().getCloseReason()).isEqualTo(CloseReason.NO_LONGER_VALID);
        assertThat(entryStatus(ids[2])).isEqualTo("OFFERED");
        assertThat(notifications(bobId, "WAITLIST_INELIGIBLE")).isEqualTo(1);
    }

    @Test
    void aWaiterInsideTheNoticeWindowEndsAsExpired() throws Exception {
        UUID[] ids = occupiedByAliceWithBobAndCarolWaiting(START, END);
        // Time passes: Bob's requested start is now closer than the 15 minute notice.
        jdbc.update("update waitlist_entries set starts_at = now() + interval '5 minutes', ends_at = now() + interval '65 minutes' where id = ?",
                ids[1]);

        cancelReservation(alice, ids[0]).andExpect(status().isOk());

        assertThat(entryStatus(ids[1])).isEqualTo("EXPIRED");
        assertThat(waitlistRepository.findById(ids[1]).orElseThrow().getCloseReason()).isEqualTo(CloseReason.START_PASSED);
        assertThat(notifications(bobId, "WAITLIST_REQUEST_EXPIRED")).isEqualTo(1);
        assertThat(entryStatus(ids[2])).isEqualTo("OFFERED");
    }

    @Test
    void aWaiterAtTheirReservationLimitKeepsWaitingAndSkipsNobodyElse() throws Exception {
        UUID[] ids = occupiedByAliceWithBobAndCarolWaiting(START, END);
        // Bob already holds the maximum (3) of active reservations of this resource.
        bookOk(bob, resourceId, at(6, "10:00"), at(6, "11:00"));
        bookOk(bob, resourceId, at(7, "10:00"), at(7, "11:00"));
        bookOk(bob, resourceId, at(8, "10:00"), at(8, "11:00"));

        cancelReservation(alice, ids[0]).andExpect(status().isOk());

        assertThat(entryStatus(ids[1])).isEqualTo("WAITING"); // transient: stays in the queue
        assertThat(entryStatus(ids[2])).isEqualTo("OFFERED"); // Carol is not held up by Bob
        // Once Bob frees a slot and the queue is settled again, he can be offered what is still free.
        UUID bobsOther = UUID.fromString(com.jayway.jsonpath.JsonPath.read(
                getAs(bob, "/api/v1/reservations/me?view=UPCOMING&size=1").andReturn().getResponse().getContentAsString(),
                "$.content[0].id"));
        cancelReservation(bob, bobsOther).andExpect(status().isOk());
        decline(carol, ids[2]).andExpect(status().isOk());
        assertThat(entryStatus(ids[1])).isEqualTo("OFFERED");
    }

    @Test
    void nonOverlappingRequestsAreOfferedIndependently() throws Exception {
        String s1 = at(5, "10:00"), e1 = at(5, "11:00"), s2 = at(5, "11:00"), e2 = at(5, "12:00");
        UUID big = bookOk(alice, resourceId, s1, e2); // one two-hour booking covers both requests
        UUID bobEntry = joinOk(bob, s1, e1);
        UUID carolEntry = joinOk(carol, s2, e2);

        cancelReservation(alice, big).andExpect(status().isOk());

        assertThat(entryStatus(bobEntry)).isEqualTo("OFFERED");
        assertThat(entryStatus(carolEntry)).isEqualTo("OFFERED");
        assertThat(overlappingBlockingPairs()).isZero();
    }

    @Test
    void ofTwoOverlappingRequestsTheEarlierWinsAndTheLaterWaitsItsTurn() throws Exception {
        UUID big = bookOk(alice, resourceId, at(5, "10:00"), at(5, "12:00"));
        UUID bobEntry = joinOk(bob, at(5, "10:00"), at(5, "11:00"));
        UUID carolEntry = joinOk(carol, at(5, "10:30"), at(5, "11:30")); // overlaps Bob's, later in the queue

        cancelReservation(alice, big).andExpect(status().isOk());

        assertThat(entryStatus(bobEntry)).isEqualTo("OFFERED");
        assertThat(entryStatus(carolEntry)).isEqualTo("WAITING");
        decline(bob, bobEntry).andExpect(status().isOk());
        assertThat(entryStatus(carolEntry)).isEqualTo("OFFERED");
        assertThat(overlappingBlockingPairs()).isZero();
    }

    @Test
    void aLaterWaiterWhoseTimeIsFreeIsOfferedEvenIfAnEarlierOverlappingWaiterWasNot() throws Exception {
        // Alice holds 10-11 and 11-12 separately; Bob wants 10-12 (earliest), Carol wants only 11-12.
        UUID first = bookOk(alice, resourceId, at(5, "10:00"), at(5, "11:00"));
        UUID second = bookOk(admin, resourceId, at(5, "11:00"), at(5, "12:00"));
        UUID bobEntry = joinOk(bob, at(5, "10:00"), at(5, "12:00"));
        UUID carolEntry = joinOk(carol, at(5, "11:00"), at(5, "12:00"));

        cancelReservation(admin, second).andExpect(status().isOk()); // 11-12 frees, 10-11 still taken

        assertThat(entryStatus(bobEntry)).isEqualTo("WAITING"); // his whole interval is not free yet
        assertThat(entryStatus(carolEntry)).isEqualTo("OFFERED"); // hers is, and she is not held up by Bob
        assertThat(first).isNotNull();
    }

    // ---- terminal states are final ----------------------------------------------------------------------

    @Test
    void cancelledEntriesAreNeverPromoted() throws Exception {
        UUID[] ids = occupiedByAliceWithBobAndCarolWaiting(START, END);
        cancelEntry(bob, ids[1]).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));

        cancelReservation(alice, ids[0]).andExpect(status().isOk());

        assertThat(entryStatus(ids[1])).isEqualTo("CANCELLED");
        assertThat(entryStatus(ids[2])).isEqualTo("OFFERED");
        assertThat(count("select count(*) from reservations where user_id = ?", bobId)).isZero();
    }

    @Test
    void bookedEntriesAreNeverPromotedAgain() throws Exception {
        UUID[] ids = occupiedByAliceWithBobAndCarolWaiting(START, END);
        cancelReservation(alice, ids[0]).andExpect(status().isOk());
        accept(bob, ids[1]).andExpect(status().isOk());

        worker.runOnce();
        worker.runOnce();

        assertThat(entryStatus(ids[1])).isEqualTo("BOOKED");
        assertThat(count("select count(*) from reservations where user_id = ?", bobId)).isEqualTo(1);
        // Cancelling Bob's confirmed reservation frees the time for Carol, not for Bob again.
        cancelReservation(bob, holdOf(ids[1])).andExpect(status().isOk());
        assertThat(entryStatus(ids[1])).isEqualTo("BOOKED");
        assertThat(entryStatus(ids[2])).isEqualTo("OFFERED");
    }

    @Test
    void cancellingAWaitingEntryAndAnOfferIsIdempotentAndRefusedAfterBooking() throws Exception {
        UUID[] ids = occupiedByAliceWithBobAndCarolWaiting(START, END);
        cancelEntry(carol, ids[2]).andExpect(status().isOk());
        cancelEntry(carol, ids[2]).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
        decline(carol, ids[2]).andExpect(status().isOk()); // a finished entry: nothing to do, nothing breaks

        cancelReservation(alice, ids[0]).andExpect(status().isOk());
        accept(bob, ids[1]).andExpect(status().isOk());
        cancelEntry(bob, ids[1]).andExpect(status().isConflict());
        decline(bob, ids[1]).andExpect(status().isConflict());
    }

    @Test
    void decliningAWaitingEntryIsRefusedBecauseThereIsNoOffer() throws Exception {
        UUID[] ids = occupiedByAliceWithBobAndCarolWaiting(START, END);
        decline(bob, ids[1]).andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(containsString("no offer")));
        accept(bob, ids[1]).andExpect(status().isConflict());
    }

    @Test
    void theOrdinaryCancelEndpointRefusesToCancelAnOfferHold() throws Exception {
        UUID[] ids = occupiedByAliceWithBobAndCarolWaiting(START, END);
        cancelReservation(alice, ids[0]).andExpect(status().isOk());

        cancelReservation(bob, holdOf(ids[1])).andExpect(status().isConflict());
        cancelReservation(admin, holdOf(ids[1])).andExpect(status().isConflict());

        assertThat(entryStatus(ids[1])).isEqualTo("OFFERED");
    }

    // ---- the resource changes while an offer is pending --------------------------------------------------

    @Test
    void anOfferOnAResourceThatBecameInactiveCannotBeAcceptedAndIsWithdrawn() throws Exception {
        UUID[] ids = occupiedByAliceWithBobAndCarolWaiting(START, END);
        cancelReservation(alice, ids[0]).andExpect(status().isOk());
        UUID hold = holdOf(ids[1]);
        setStatus(resourceId, com.slotwise.resource.ResourceStatus.INACTIVE);

        accept(bob, ids[1]).andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.detail").value(containsString("no longer open")));

        assertThat(entryStatus(ids[1])).isEqualTo("INELIGIBLE");
        assertThat(reservationStatus(hold)).isEqualTo("CANCELLED");
        // Carol's request is invalid too on an inactive resource; the queue ends cleanly.
        assertThat(entryStatus(ids[2])).isEqualTo("INELIGIBLE");
        assertThat(count("select count(*) from reservations where status in ('CONFIRMED','OFFERED')")).isZero();
    }

    @Test
    void maintenanceScheduledOverAnOfferedTimeWithdrawsTheOfferOnAcceptance() throws Exception {
        UUID[] ids = occupiedByAliceWithBobAndCarolWaiting(START, END);
        cancelReservation(alice, ids[0]).andExpect(status().isOk());
        LocalDate day = day(5);
        addMaintenance(resourceId, day + "T09:00:00Z", day + "T12:00:00Z", "Repairs");

        accept(bob, ids[1]).andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.detail").value(containsString("maintenance")));

        assertThat(entryStatus(ids[1])).isEqualTo("INELIGIBLE");
    }

    @Test
    void theWorkerClosesWaitingEntriesWhoseStartCameTooClose() throws Exception {
        UUID reservation = bookOk(alice, resourceId, START, END);
        UUID entry = joinOk(bob, START, END);
        jdbc.update("update waitlist_entries set starts_at = now() + interval '5 minutes', ends_at = now() + interval '65 minutes' where id = ?", entry);

        worker.runOnce();

        assertThat(entryStatus(entry)).isEqualTo("EXPIRED");
        assertThat(reservationStatus(reservation)).isEqualTo("CONFIRMED");
    }

    @Test
    void aQueueLeftBehindByAMissedTriggerIsServedByTheWorker() throws Exception {
        // Simulates a crash between "time released" and "queue notified": the time is free, Bob is still WAITING.
        UUID reservation = bookOk(alice, resourceId, START, END);
        UUID entry = joinOk(bob, START, END);
        jdbc.update("update reservations set status = 'CANCELLED', cancelled_at = now() where id = ?", reservation);
        assertThat(entryStatus(entry)).isEqualTo("WAITING");

        worker.runOnce();

        assertThat(entryStatus(entry)).isEqualTo("OFFERED");
    }
}
