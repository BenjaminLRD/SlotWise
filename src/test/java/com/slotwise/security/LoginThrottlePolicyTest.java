package com.slotwise.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.slotwise.security.LoginThrottleTest.MutableClock;

/**
 * The throttle's policy under pressure: a full store, a flood of invented keys, a deliberate attempt to lock an account's real
 * owner out from many addresses, and parallel callers. Everything is deterministic (a hand-moved clock, fixed keys).
 */
class LoginThrottlePolicyTest {

    private static final int CAP = 20;

    private final MutableClock clock = new MutableClock();
    // 3 per address+account, 6 per address, 8 per account, 10 minute window, CAP tracked keys per window, recognized for 14 days
    private final LoginThrottle throttle = new LoginThrottle(clock, 3, 6, 8, Duration.ofMinutes(10), CAP, Duration.ofDays(14));

    private boolean attempt(String account, String client) {
        return throttle.acquire(account, client).allowed();
    }

    /** A real sign-in: counted, then reported as successful. */
    private boolean signIn(String account, String client) {
        boolean allowed = attempt(account, client);
        if (allowed) {
            throttle.succeeded(account, client);
        }
        return allowed;
    }

    // ---- capacity pressure -----------------------------------------------------------------------------

    @Test
    void aFloodOfInventedKeysCannotFlushAnExistingBlock() {
        for (int i = 0; i < 3; i++) {
            attempt("victim@x.com", "203.0.113.9");
        }
        assertThat(attempt("victim@x.com", "203.0.113.9")).as("blocked").isFalse();

        for (int i = 0; i < 2_000; i++) {                               // 2,000 other (address, account) pairs, one attempt each
            assertThat(attempt("noise" + i + "@x.com", "198.51." + (i / 250) + "." + (i % 250))).isTrue();
        }

        assertThat(attempt("victim@x.com", "203.0.113.9")).as("the exhausted entry is the last one the store would forget").isFalse();
        assertThat(throttle.trackedKeys()).as("and the store stayed within its cap").isLessThanOrEqualTo(3 * CAP);
    }

    @Test
    void aFullStoreNeverFailsClosedAndNobodyIsLockedOutByPressure() {
        for (int i = 0; i < 200; i++) {                                 // fill the store with EXHAUSTED entries only
            for (int attempt = 0; attempt < 3; attempt++) {
                attempt("pressure" + i + "@x.com", "192.0.2." + i);
            }
        }
        assertThat(throttle.trackedKeys()).isLessThanOrEqualTo(3 * CAP);

        assertThat(attempt("fresh.user@x.com", "198.51.100.1")).as("a new key is always admitted, whatever the pressure").isTrue();
        assertThat(attempt("fresh.user@x.com", "198.51.100.1")).isTrue();

        clock.advance(Duration.ofMinutes(10));
        assertThat(attempt("pressure0@x.com", "192.0.2.0")).as("everything recovers when the windows end").isTrue();
        assertThat(attempt("pressure199@x.com", "192.0.2.199")).isTrue();
    }

    @Test
    void windowsThatHaveEndedAreDroppedBeforeLiveOnes() {
        for (int i = 0; i < CAP; i++) {
            attempt("old" + i + "@x.com", "10.1.0." + i);
        }
        clock.advance(Duration.ofMinutes(10));                          // all of them have ended
        for (int i = 0; i < 3; i++) {
            attempt("live@x.com", "10.9.9.9");                          // a live, soon exhausted entry
        }
        for (int i = 0; i < CAP; i++) {
            attempt("new" + i + "@x.com", "10.2.0." + i);               // pressure: forces the store to choose
        }

        assertThat(attempt("live@x.com", "10.9.9.9")).as("the live block survived: ended windows were dropped first").isFalse();
        assertThat(throttle.trackedKeys()).isLessThanOrEqualTo(3 * CAP);
    }

    // ---- concurrency -----------------------------------------------------------------------------------

    @Test
    void parallelAttemptsOnOneKeyNeverExceedTheAllowance() throws Exception {
        AtomicInteger allowed = new AtomicInteger();
        runInParallel(16, 100, (thread, i) -> {
            if (attempt("target@x.com", "10.0.0.1")) {
                allowed.incrementAndGet();
            }
            return null;
        });
        assertThat(allowed.get()).as("exactly the per-address-and-account allowance got through, however the threads interleave").isEqualTo(3);
    }

    @Test
    void parallelFloodsOfDistinctKeysKeepTheStoreBoundedAndNeverThrow() throws Exception {
        runInParallel(16, 3_000, (thread, i) -> {
            String account = "u" + thread + "-" + i + "@x.com";
            String client = "10." + thread + "." + (i / 250) + "." + (i % 250);
            if (attempt(account, client) && i % 3 == 0) {
                throttle.succeeded(account, client);
            }
            return null;
        });
        assertThat(throttle.trackedKeys()).isLessThanOrEqualTo(3 * CAP);
        assertThat(throttle.recognizedPairs()).isLessThanOrEqualTo(CAP);
    }

    private interface Work {
        Object run(int thread, int iteration) throws Exception;
    }

    private static void runInParallel(int threads, int iterations, Work work) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        for (int t = 0; t < threads; t++) {
            int thread = t;
            Callable<Object> body = () -> {
                go.await();
                for (int i = 0; i < iterations; i++) {
                    work.run(thread, i);
                }
                return null;
            };
            futures.add(pool.submit(body));
        }
        go.countDown();
        for (Future<?> future : futures) {
            future.get();       // rethrows anything a worker threw
        }
        pool.shutdown();
    }

    // ---- the account ceiling and denial of service --------------------------------------------------------

    @Test
    void anAddressTheOwnerSignedInFromStaysUsableWhileAnAttackerExhaustsTheAccountCeiling() {
        assertThat(signIn("owner@x.com", "198.51.100.7")).isTrue();     // the owner's usual address becomes recognized

        for (int i = 0; i < 8; i++) {                                    // an attacker spreads guesses over 8 addresses
            assertThat(attempt("owner@x.com", "192.0.2." + (i + 1))).isTrue();
        }
        assertThat(attempt("owner@x.com", "192.0.2.99")).as("the ceiling is exhausted for unknown addresses").isFalse();

        assertThat(signIn("owner@x.com", "198.51.100.7")).as("the owner, from the recognized address, is not denied").isTrue();
        assertThat(attempt("owner@x.com", "203.0.113.50")).as("a brand-new address waits for the window to end").isFalse();
        clock.advance(Duration.ofMinutes(10));
        assertThat(attempt("owner@x.com", "203.0.113.50")).as("and is admitted again: nothing is permanent").isTrue();
    }

    @Test
    void anAttackerCannotBecomeRecognizedWithoutTheCorrectPassword() {
        for (int i = 0; i < 3; i++) {
            attempt("owner@x.com", "192.0.2.1");                         // failures never recognize anything
        }
        assertThat(throttle.recognizedPairs()).isZero();
    }

    @Test
    void aRecognizedAddressIsStillSubjectToItsOwnPairAndAddressLimits() {
        assertThat(signIn("owner@x.com", "198.51.100.7")).isTrue();

        for (int i = 0; i < 3; i++) {
            assertThat(attempt("owner@x.com", "198.51.100.7")).isTrue();  // wrong passwords from the recognized address
        }
        assertThat(attempt("owner@x.com", "198.51.100.7")).as("a stolen session or a mistyped password cannot be hammered from there either").isFalse();
    }

    @Test
    void recognitionExpiresAndOtherPeoplesGuessesStayCountedAfterTheOwnersSuccess() {
        assertThat(signIn("owner@x.com", "198.51.100.7")).isTrue();
        for (int i = 0; i < 8; i++) {
            attempt("owner@x.com", "192.0.2." + (i + 1));
        }
        signIn("owner@x.com", "198.51.100.7");                           // the owner signs in again: must not reset the attacker's count
        assertThat(attempt("owner@x.com", "192.0.2.77")).as("the ceiling still stands for strangers").isFalse();

        clock.advance(Duration.ofDays(15));                              // recognition lapses (and the window is long over)
        for (int i = 0; i < 8; i++) {
            attempt("owner@x.com", "192.0.2." + (i + 1));
        }
        assertThat(attempt("owner@x.com", "198.51.100.7")).as("no longer recognized, so it falls under the ceiling again").isFalse();
    }

    @Test
    void recognitionIsAPerAccountPairNotAGlobalPass() {
        assertThat(signIn("owner@x.com", "198.51.100.7")).isTrue();
        for (int i = 0; i < 8; i++) {
            attempt("other@x.com", "192.0.2." + (i + 1));
        }
        assertThat(attempt("other@x.com", "198.51.100.7")).as("recognized for owner@, not for other@").isFalse();
    }

    @Test
    void recognitionCanBeSwitchedOff() {
        LoginThrottle strict = new LoginThrottle(clock, 3, 6, 8, Duration.ofMinutes(10), CAP, Duration.ZERO);
        strict.acquire("owner@x.com", "198.51.100.7");
        strict.succeeded("owner@x.com", "198.51.100.7");
        assertThat(strict.recognizedPairs()).isZero();
    }

    @Test
    void theRecognizedAddressListIsBounded() {
        for (int i = 0; i < 500; i++) {
            signIn("user" + i + "@x.com", "10.0." + (i / 250) + "." + (i % 250));
        }
        assertThat(throttle.recognizedPairs()).isLessThanOrEqualTo(CAP);
    }
}
