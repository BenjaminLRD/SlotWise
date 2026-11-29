package com.slotwise.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;

class LoginThrottleTest {

    /** A clock the test moves by hand. */
    static final class MutableClock extends Clock {
        private Instant now = Instant.parse("2031-05-14T10:00:00Z");

        void advance(Duration by) {
            now = now.plus(by);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    private final MutableClock clock = new MutableClock();
    // 3 per address+account, 6 per address, 8 per account, 10 minute window, 20 tracked keys per window
    private final LoginThrottle throttle = new LoginThrottle(clock, 3, 6, 8, Duration.ofMinutes(10), 20, Duration.ofDays(14));

    private boolean attempt(String account, String client) {
        return throttle.acquire(account, client).allowed();
    }

    @Test
    void theAttemptAfterTheLimitIsRefusedWithTheTimeLeftInTheWindow() {
        assertThat(attempt("alice@x.com", "10.0.0.1")).isTrue();
        assertThat(attempt("alice@x.com", "10.0.0.1")).isTrue();
        assertThat(attempt("alice@x.com", "10.0.0.1")).isTrue();

        LoginThrottle.Permit refused = throttle.acquire("alice@x.com", "10.0.0.1");
        assertThat(refused.allowed()).isFalse();
        assertThat(refused.retryAfterSeconds()).isEqualTo(600);
        clock.advance(Duration.ofMinutes(4));
        assertThat(throttle.acquire("alice@x.com", "10.0.0.1").retryAfterSeconds()).isEqualTo(360);
    }

    @Test
    void theBlockEndsByItselfWhenTheWindowEndsAndBlockedAttemptsNeverExtendIt() {
        for (int i = 0; i < 3; i++) {
            attempt("alice@x.com", "10.0.0.1");
        }
        clock.advance(Duration.ofMinutes(9));
        for (int i = 0; i < 50; i++) {
            assertThat(attempt("alice@x.com", "10.0.0.1")).as("still blocked, and hammering does not push the end back").isFalse();
        }
        clock.advance(Duration.ofMinutes(1)); // the 10 minute window of the first attempt is over

        assertThat(attempt("alice@x.com", "10.0.0.1")).as("recovered without any manual step").isTrue();
    }

    @Test
    void aSuccessfulSignInClearsTheAccountAndGivesTheAttemptBack() {
        attempt("alice@x.com", "10.0.0.1");
        attempt("alice@x.com", "10.0.0.1");
        throttle.succeeded("alice@x.com", "10.0.0.1");

        for (int i = 0; i < 3; i++) {
            assertThat(attempt("alice@x.com", "10.0.0.1")).as("a fresh allowance after the success").isTrue();
        }
        assertThat(attempt("alice@x.com", "10.0.0.1")).isFalse();
    }

    @Test
    void anotherAddressIsNotAffectedByAGuessersBlock() {
        for (int i = 0; i < 4; i++) {
            attempt("victim@x.com", "203.0.113.9");   // the attacker's address
        }
        assertThat(attempt("victim@x.com", "203.0.113.9")).isFalse();
        assertThat(attempt("victim@x.com", "198.51.100.7")).as("the account's owner, from elsewhere").isTrue();
    }

    @Test
    void oneAddressTryingManyAccountsIsStoppedByTheAddressLimit() {
        for (int i = 0; i < 6; i++) {
            assertThat(attempt("user" + i + "@x.com", "203.0.113.9")).isTrue();
        }
        assertThat(attempt("user6@x.com", "203.0.113.9")).isFalse();
        assertThat(attempt("user7@x.com", "198.51.100.7")).as("other addresses are fine").isTrue();
    }

    @Test
    void guessingSpreadOverManyAddressesIsStoppedByTheAccountCeilingAndItExpires() {
        for (int i = 0; i < 8; i++) {
            assertThat(attempt("victim@x.com", "198.51.100." + i)).isTrue();
        }
        assertThat(attempt("victim@x.com", "192.0.2.1")).as("ceiling reached for the account").isFalse();
        clock.advance(Duration.ofMinutes(10));
        assertThat(attempt("victim@x.com", "192.0.2.1")).as("and it ends by itself: nothing is locked permanently").isTrue();
    }

    @Test
    void existingAndMissingAccountsAreCountedTheSame() {
        for (int i = 0; i < 3; i++) {
            attempt("exists@x.com", "10.0.0.1");
            attempt("ghost@x.com", "10.0.0.2");
        }
        assertThat(attempt("exists@x.com", "10.0.0.1")).isFalse();
        assertThat(attempt("ghost@x.com", "10.0.0.2")).isFalse();
    }

    @Test
    void memoryIsBoundedHoweverManyNamesAndAddressesAreInvented() {
        for (int i = 0; i < 5_000; i++) {
            attempt("name" + i + "@x.com", "10.0." + (i / 250) + "." + (i % 250));
        }
        assertThat(throttle.trackedKeys()).as("three windows of at most 20 keys each").isLessThanOrEqualTo(3 * 20);
    }

    @Test
    void invalidConfigurationIsRejectedAtStartUp() {
        assertThatThrownBy(() -> new LoginThrottle(clock, 0, 6, 8, Duration.ofMinutes(10), 20, Duration.ofDays(14))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new LoginThrottle(clock, 3, 6, 8, Duration.ZERO, 20, Duration.ofDays(14))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new LoginThrottle(clock, 3, 6, 8, Duration.ofMinutes(10), 1, Duration.ofDays(14))).isInstanceOf(IllegalArgumentException.class);
    }
}
