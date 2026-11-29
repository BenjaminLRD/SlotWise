package com.slotwise.reservation;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;

import com.slotwise.common.exception.BusinessRuleException;
import com.slotwise.reservation.ReservationPolicy.Rules;
import com.slotwise.resource.TimeInterval;

/**
 * The booking and cancellation rules as pure functions (no Spring, no database, the clock is a parameter), so
 * every rule can be unit tested exactly. Violations are {@link BusinessRuleException}s (HTTP 422).
 */
public final class ReservationRules {

    private ReservationRules() {
    }

    /**
     * Validates a requested interval against a resource's policy.
     *
     * @param zone        the resource's zone; the slot grid is anchored at its local midnight
     * @param now         the current instant
     * @param activeCount the user's confirmed, not yet ended reservations of this resource
     */
    public static void validateBooking(Rules rules, TimeInterval requested, ZoneId zone, Instant now, long activeCount) {
        long minutes = Duration.between(requested.start(), requested.end()).toMinutes();
        boolean wholeMinutes = Duration.between(requested.start(), requested.end()).toSeconds() % 60 == 0;
        if (!wholeMinutes) {
            throw new BusinessRuleException("A reservation must last a whole number of minutes.");
        }
        if (minutes < rules.minDurationMinutes()) {
            throw new BusinessRuleException("A reservation must last at least " + rules.minDurationMinutes() + " minutes.");
        }
        if (minutes > rules.maxDurationMinutes()) {
            throw new BusinessRuleException("A reservation can last at most " + rules.maxDurationMinutes() + " minutes.");
        }
        if (minutes % rules.slotMinutes() != 0) {
            throw new BusinessRuleException("The duration must be a multiple of " + rules.slotMinutes() + " minutes.");
        }
        LocalTime localStart = requested.start().atZone(zone).toLocalTime();
        if (localStart.getSecond() != 0 || localStart.getNano() != 0
                || (localStart.getHour() * 60 + localStart.getMinute()) % rules.slotMinutes() != 0) {
            throw new BusinessRuleException("The start time must fall on a " + rules.slotMinutes()
                    + "-minute boundary of the resource's local clock.");
        }
        if (requested.start().isBefore(now.plus(Duration.ofMinutes(rules.minNoticeMinutes())))) {
            throw new BusinessRuleException("A reservation must start at least " + rules.minNoticeMinutes()
                    + " minutes from now.");
        }
        if (requested.start().isAfter(now.plus(Duration.ofDays(rules.maxAdvanceDays())))) {
            throw new BusinessRuleException("A reservation cannot start more than " + rules.maxAdvanceDays()
                    + " days in advance.");
        }
        if (activeCount >= rules.maxActivePerUser()) {
            throw new BusinessRuleException("You already hold the maximum of " + rules.maxActivePerUser()
                    + " active reservations for this resource.");
        }
    }

    /**
     * Cancellation rules. The cutoff binds owners only; an administrator ({@code privileged}) may cancel any
     * reservation that has not ended. Nobody can cancel a reservation that is over.
     */
    public static void validateCancellation(Rules rules, Instant startsAt, Instant endsAt, Instant now,
            boolean privileged) {
        if (!now.isBefore(endsAt)) {
            throw new BusinessRuleException("A reservation that has ended cannot be cancelled.");
        }
        if (!privileged && now.isAfter(startsAt.minus(Duration.ofMinutes(rules.cancellationCutoffMinutes())))) {
            throw new BusinessRuleException("Reservations can only be cancelled until "
                    + rules.cancellationCutoffMinutes() + " minutes before they start.");
        }
    }
}
