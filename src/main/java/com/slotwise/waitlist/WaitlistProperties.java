package com.slotwise.waitlist;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Waitlist settings ({@code slotwise.waitlist.*}). Invalid values stop the application at start-up rather than
 * producing surprising offers later.
 *
 * @param offerDuration    how long an offered user has to accept (1 minute to 24 hours, default 10 minutes)
 * @param maxActivePerUser active waiting or offered entries one user may hold per resource (1 to 50, default 5)
 * @param worker           the background sweep that expires offers and serves the queue
 */
@ConfigurationProperties(prefix = "slotwise.waitlist")
public record WaitlistProperties(
        @DefaultValue("PT10M") Duration offerDuration,
        @DefaultValue("5") int maxActivePerUser,
        @DefaultValue Worker worker) {

    public static final Duration MIN_OFFER = Duration.ofMinutes(1);
    public static final Duration MAX_OFFER = Duration.ofHours(24);

    public WaitlistProperties {
        if (offerDuration.compareTo(MIN_OFFER) < 0 || offerDuration.compareTo(MAX_OFFER) > 0) {
            throw new IllegalArgumentException(
                    "slotwise.waitlist.offer-duration must be between 1 minute and 24 hours, but was " + offerDuration);
        }
        if (maxActivePerUser < 1 || maxActivePerUser > 50) {
            throw new IllegalArgumentException("slotwise.waitlist.max-active-per-user must be between 1 and 50.");
        }
    }

    /** @param enabled whether the scheduled sweep runs; @param interval delay between sweeps (default 30 seconds) */
    public record Worker(@DefaultValue("true") boolean enabled, @DefaultValue("PT30S") Duration interval) {

        public Worker {
            if (interval.compareTo(Duration.ofMillis(100)) < 0 || interval.compareTo(Duration.ofHours(1)) > 0) {
                throw new IllegalArgumentException("slotwise.waitlist.worker.interval must be between 100 ms and 1 hour.");
            }
        }
    }
}
