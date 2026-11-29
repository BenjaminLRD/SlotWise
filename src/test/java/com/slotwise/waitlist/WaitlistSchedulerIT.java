package com.slotwise.waitlist;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/**
 * The real scheduled trigger: with the worker enabled and a short interval, an offer that runs out is released
 * and the next waiter is offered the time without anyone calling anything.
 */
@TestPropertySource(properties = { "slotwise.waitlist.worker.enabled=true", "slotwise.waitlist.worker.interval=PT0.2S" })
class WaitlistSchedulerIT extends WaitlistIntegrationTest {

    @Test
    void theScheduledWorkerExpiresOffersAndServesTheQueueByItself() throws Exception {
        UUID[] ids = occupiedByAliceWithBobAndCarolWaiting(at(5, "10:00"), at(5, "11:00"));
        cancelReservation(alice, ids[0]).andExpect(status().isOk());
        UUID bobHold = holdOf(ids[1]);
        expireOffer(ids[1]);

        long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
        while (!"OFFERED".equals(entryStatus(ids[2])) && System.nanoTime() < deadline) {
            Thread.sleep(100);
        }

        assertThat(entryStatus(ids[1])).isEqualTo("EXPIRED");
        assertThat(reservationStatus(bobHold)).isEqualTo("CANCELLED");
        assertThat(entryStatus(ids[2])).isEqualTo("OFFERED");
        assertThat(overlappingBlockingPairs()).isZero();
    }
}
