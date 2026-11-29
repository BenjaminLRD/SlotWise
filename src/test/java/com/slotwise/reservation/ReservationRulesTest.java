package com.slotwise.reservation;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.ZoneId;

import org.junit.jupiter.api.Test;

import com.slotwise.common.exception.BusinessRuleException;
import com.slotwise.reservation.ReservationPolicy.Rules;
import com.slotwise.resource.TimeInterval;

class ReservationRulesTest {

    private static final ZoneId UTC = ZoneId.of("UTC");
    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    private static final Instant NOW = Instant.parse("2026-06-10T08:00:00Z");
    /** min 30, max 240, slot 30, 30 days ahead, 15 minutes notice, cancel 60 minutes before, 3 active. */
    private static final Rules RULES = ReservationPolicy.DEFAULTS;

    private static TimeInterval at(String start, String end) {
        return new TimeInterval(Instant.parse("2026-06-10T" + start + ":00Z"), Instant.parse("2026-06-10T" + end + ":00Z"));
    }

    private static void book(Rules rules, TimeInterval interval, ZoneId zone, long active) {
        ReservationRules.validateBooking(rules, interval, zone, NOW, active);
    }

    @Test
    void aWellFormedBookingPasses() {
        assertThatCode(() -> book(RULES, at("10:00", "11:00"), UTC, 0)).doesNotThrowAnyException();
        assertThatCode(() -> book(RULES, at("10:00", "14:00"), UTC, 2)).doesNotThrowAnyException();
    }

    @Test
    void durationMustRespectMinimumAndMaximum() {
        assertThatThrownBy(() -> book(RULES, at("10:00", "10:15"), UTC, 0)).isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("at least 30");
        assertThatThrownBy(() -> book(RULES, at("10:00", "14:30"), UTC, 0)).isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("at most 240");
        assertThatCode(() -> book(RULES, at("10:00", "10:30"), UTC, 0)).doesNotThrowAnyException();   // exactly min
        assertThatCode(() -> book(RULES, at("10:00", "14:00"), UTC, 0)).doesNotThrowAnyException();   // exactly max
    }

    @Test
    void durationAndStartMustFollowTheSlotGranularity() {
        Rules fifteen = new Rules(15, 240, 15, 30, 0, 60, 3);
        assertThatCode(() -> book(fifteen, at("10:15", "10:45"), UTC, 0)).doesNotThrowAnyException();
        assertThatThrownBy(() -> book(RULES, at("10:00", "10:45"), UTC, 0)).hasMessageContaining("multiple of 30");
        assertThatThrownBy(() -> book(RULES, at("10:15", "11:15"), UTC, 0)).hasMessageContaining("30-minute boundary");
    }

    @Test
    void theSlotGridIsAnchoredAtTheResourcesLocalClockNotUtc() {
        Rules sixty = new Rules(60, 240, 60, 30, 0, 60, 3);
        // 10:00 Berlin (CEST) is 08:00Z: on the grid locally. In India (UTC+5:30) 08:00Z would be 13:30: off the grid.
        assertThatCode(() -> book(sixty, at("08:00", "09:00"), BERLIN, 0)).doesNotThrowAnyException();
        assertThatThrownBy(() -> book(sixty, at("08:00", "09:00"), ZoneId.of("Asia/Kolkata"), 0))
                .hasMessageContaining("boundary");
    }

    @Test
    void secondsAreRejected() {
        TimeInterval odd = new TimeInterval(Instant.parse("2026-06-10T10:00:30Z"), Instant.parse("2026-06-10T11:00:30Z"));
        assertThatThrownBy(() -> book(RULES, odd, UTC, 0)).isInstanceOf(BusinessRuleException.class);
    }

    @Test
    void minimumNoticeIsEnforcedFromNow() {
        // now is 08:00; 15 minutes notice -> earliest start 08:15
        assertThatThrownBy(() -> book(RULES, at("08:00", "09:00"), UTC, 0)).hasMessageContaining("15 minutes from now");
        assertThatCode(() -> book(new Rules(30, 240, 30, 30, 0, 60, 3), at("08:00", "09:00"), UTC, 0))
                .doesNotThrowAnyException(); // no notice required: starting right now is fine
        assertThatThrownBy(() -> book(new Rules(30, 240, 30, 30, 0, 60, 3), at("07:30", "08:30"), UTC, 0))
                .hasMessageContaining("minutes from now"); // the past is never allowed
    }

    @Test
    void theAdvanceWindowIsEnforced() {
        // "now" is 2026-06-10T08:00Z, so exactly 30 days later is the last allowed start instant.
        TimeInterval day30 = new TimeInterval(Instant.parse("2026-07-10T08:00:00Z"), Instant.parse("2026-07-10T09:00:00Z"));
        TimeInterval day31 = new TimeInterval(Instant.parse("2026-07-10T08:30:00Z"), Instant.parse("2026-07-10T09:30:00Z"));
        assertThatCode(() -> book(RULES, day30, UTC, 0)).doesNotThrowAnyException();
        assertThatThrownBy(() -> book(RULES, day31, UTC, 0)).hasMessageContaining("30 days in advance");
    }

    @Test
    void theActiveReservationLimitIsEnforced() {
        assertThatCode(() -> book(RULES, at("10:00", "11:00"), UTC, 2)).doesNotThrowAnyException();
        assertThatThrownBy(() -> book(RULES, at("10:00", "11:00"), UTC, 3)).hasMessageContaining("maximum of 3");
    }

    // ---- cancellation ---------------------------------------------------------------------------------

    @Test
    void ownersCanCancelUntilTheCutoff() {
        Instant start = Instant.parse("2026-06-10T10:00:00Z");
        Instant end = Instant.parse("2026-06-10T11:00:00Z");
        // cutoff 60 minutes -> allowed up to and including 09:00
        assertThatCode(() -> ReservationRules.validateCancellation(RULES, start, end, Instant.parse("2026-06-10T09:00:00Z"), false))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> ReservationRules.validateCancellation(RULES, start, end, Instant.parse("2026-06-10T09:00:01Z"), false))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("60 minutes before");
    }

    @Test
    void administratorsAreNotBoundByTheCutoffButNobodyCanCancelAFinishedReservation() {
        Instant start = Instant.parse("2026-06-10T10:00:00Z");
        Instant end = Instant.parse("2026-06-10T11:00:00Z");
        assertThatCode(() -> ReservationRules.validateCancellation(RULES, start, end, Instant.parse("2026-06-10T10:30:00Z"), true))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> ReservationRules.validateCancellation(RULES, start, end, end, true))
                .hasMessageContaining("ended");
        assertThatThrownBy(() -> ReservationRules.validateCancellation(RULES, start, end, end.plusSeconds(1), false))
                .hasMessageContaining("ended");
    }

    @Test
    void aZeroCutoffAllowsCancellingUntilTheStart() {
        Rules noCutoff = new Rules(30, 240, 30, 30, 0, 0, 3);
        Instant start = Instant.parse("2026-06-10T10:00:00Z");
        assertThatCode(() -> ReservationRules.validateCancellation(noCutoff, start, start.plusSeconds(3600), start, false))
                .doesNotThrowAnyException();
    }
}
