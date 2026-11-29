package com.slotwise.resource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.ZoneId;

import org.junit.jupiter.api.Test;

import com.slotwise.common.exception.BadRequestException;
import com.slotwise.common.exception.BusinessRuleException;

class ZonedInputTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");

    @Test
    void localDateTimesAreInterpretedInTheResourceZone() {
        assertThat(ZonedInput.parse("2026-06-10T12:00", BERLIN)).isEqualTo(Instant.parse("2026-06-10T10:00:00Z"));
        assertThat(ZonedInput.parse("2026-01-10T12:00", BERLIN)).isEqualTo(Instant.parse("2026-01-10T11:00:00Z"));
        assertThat(ZonedInput.parse("2026-06-10T12:00", ZoneId.of("UTC"))).isEqualTo(Instant.parse("2026-06-10T12:00:00Z"));
    }

    @Test
    void textWithAnOffsetIsAnExactInstantRegardlessOfTheZone() {
        assertThat(ZonedInput.parse("2026-06-10T12:00:00+05:00", BERLIN)).isEqualTo(Instant.parse("2026-06-10T07:00:00Z"));
        assertThat(ZonedInput.parse("2026-06-10T12:00:00Z", BERLIN)).isEqualTo(Instant.parse("2026-06-10T12:00:00Z"));
    }

    @Test
    void aLocalTimeInTheSpringGapIsRejected() {
        assertThatThrownBy(() -> ZonedInput.parse("2026-03-29T02:30", BERLIN))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("does not exist");
    }

    @Test
    void anAmbiguousAutumnTimeMeansTheFirstOccurrenceAndAnOffsetSelectsTheSecond() {
        assertThat(ZonedInput.parse("2026-10-25T02:30", BERLIN)).isEqualTo(Instant.parse("2026-10-25T00:30:00Z"));
        assertThat(ZonedInput.parse("2026-10-25T02:30:00+01:00", BERLIN)).isEqualTo(Instant.parse("2026-10-25T01:30:00Z"));
    }

    @Test
    void garbageIsABadRequest() {
        assertThatThrownBy(() -> ZonedInput.parse("tomorrow noon", BERLIN)).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> ZonedInput.parse("2026-13-40T99:00", BERLIN)).isInstanceOf(BadRequestException.class);
    }
}
