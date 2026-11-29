package com.slotwise.waitlist;

import java.time.Clock;
import java.util.List;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.slotwise.common.web.DatabaseErrors;

/**
 * The background sweep: expires offers that ran out and serves waiting entries whose time has become free, so
 * the queue never depends on someone visiting a page. Everything it knows is read from the database on every
 * run, so a restart loses nothing and an offer that expired while the application was down is released on the
 * first run afterwards.
 *
 * <p>It is safe to run repeatedly and in several application instances at once: each resource is settled in its
 * own transaction under that resource's row lock, and settling is idempotent. A failure on one resource is
 * logged (ids only, no personal data) and does not stop the others; the next run tries again.
 */
@Component
class WaitlistWorker {

    private static final Logger log = LoggerFactory.getLogger(WaitlistWorker.class);

    private final WaitlistRepository entries;
    private final WaitlistOperations operations;
    private final Clock clock;
    private final WaitlistProperties properties;

    WaitlistWorker(WaitlistRepository entries, WaitlistOperations operations, Clock clock,
            WaitlistProperties properties) {
        this.properties = properties;
        this.entries = entries;
        this.operations = operations;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${slotwise.waitlist.worker.interval:PT30S}",
            initialDelayString = "${slotwise.waitlist.worker.interval:PT30S}")
    void scheduled() {
        if (properties.worker().enabled()) {
            runOnce();
        }
    }

    /** One sweep; returns how many resources were settled successfully. Also called directly by tests. */
    int runOnce() {
        List<UUID> resourceIds = entries.findResourcesNeedingSettle(clock.instant());
        int settled = 0;
        for (UUID resourceId : resourceIds) {
            try {
                operations.settleResource(resourceId);
                settled++;
            } catch (RuntimeException ex) {
                DatabaseErrors.error(log, "Waitlist sweep failed for resource " + resourceId + "; it will be retried on the next run", ex);
            }
        }
        return settled;
    }
}
