package com.slotwise.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * A conservative brake on password guessing, shared by the browser form and the JSON login.
 *
 * <p><b>What is counted.</b> Every <em>attempt</em> is counted before the password is checked, not after it fails, so
 * a burst of parallel guesses cannot get past the limit while the first failures are still being recorded. A successful
 * sign-in clears that client's counter for the account and gives the attempt back to the client's address counter.
 *
 * <p><b>Three independent fixed windows</b> ({@code window} long; the first attempt starts it):
 * <ul>
 *   <li>one <em>client address + account</em> pair: {@code perPair} attempts. The usual brake: a guesser is stopped after a
 *       few tries, while the account's owner, who has a different address, is not affected at all;</li>
 *   <li>one <em>client address</em> across all accounts: {@code perClient}. Stops one machine spraying many accounts;</li>
 *   <li>one <em>account</em> from everywhere: {@code perAccount}. A ceiling against guessing spread over many addresses.</li>
 * </ul>
 * Blocked attempts do not extend a block. Existing and non-existing accounts are counted identically, so the throttle
 * reveals nothing about which accounts exist.
 *
 * <p><b>The account ceiling and denial of service.</b> Anything that limits an account from everywhere can be used to keep the
 * real owner out: with enough addresses an attacker can exhaust the ceiling on purpose, and repeat it every window. So the
 * ceiling applies to addresses the account has <em>not</em> signed in from recently. A client address that signed in to this
 * account successfully within {@code recognizedFor} is <em>recognized</em>: it is exempt from the account ceiling (it is still
 * subject to its own pair and address limits, so a stolen session cookie or a mistyped password cannot be hammered from
 * there). The attacker would first need the password to become recognized. Trade-off, accepted and documented: while the
 * ceiling is exhausted, the owner on a brand-new address waits for the window to end (at most {@code window}); nothing is
 * ever locked permanently. Recognition lives in memory like everything else here, so a restart forgets it.
 *
 * <p><b>Storage and pressure.</b> In memory (the documented single-instance model; sessions are in memory too): three maps and
 * the recognized-address map, each capped at {@code maxEntries} keys, so memory is bounded however many addresses or names an
 * attacker invents (names are length-capped by the caller). When a window map is full, the entry to drop is chosen by
 * policy, never blindly: (1) a window that has already ended, (2) otherwise the least recently used entry that has <em>not</em>
 * reached its limit, (3) only if every one of the first candidates is exhausted, the least recently used one. Exhausted
 * (blocked) entries are therefore the last to go, and an attacker cannot flush a block by flooding other keys; a flood only
 * ever costs the attacker at least {@code maxEntries} requests to make the throttle forget a single low-count key. The throttle
 * never fails closed under pressure (a new key is always admitted), so pressure cannot lock anyone out. Keys are never logged:
 * the log carries the scope and a short hash. Nothing here stores a password.
 */
@Component
public class LoginThrottle {

    private static final Logger log = LoggerFactory.getLogger(LoginThrottle.class);

    /** How many entries, oldest first, an eviction looks at (bounds the work per insertion). */
    private static final int EVICTION_SCAN = 64;

    /** Outcome of {@link #acquire}. */
    public record Permit(boolean allowed, long retryAfterSeconds) {
        static final Permit ALLOWED = new Permit(true, 0);
    }

    private final Clock clock;
    private final long windowMillis;
    private final long recognizedMillis;
    private final int maxEntries;
    private final Tracker pairs;
    private final Tracker clients;
    private final Tracker accounts;
    /** pair key to the time of its last successful sign-in; access-ordered, capped. */
    private final LinkedHashMap<String, Long> recognized;

    LoginThrottle(Clock clock,
            @Value("${slotwise.security.login-throttle.per-pair:5}") int perPair,
            @Value("${slotwise.security.login-throttle.per-client:30}") int perClient,
            @Value("${slotwise.security.login-throttle.per-account:50}") int perAccount,
            @Value("${slotwise.security.login-throttle.window:PT15M}") Duration window,
            @Value("${slotwise.security.login-throttle.max-entries:10000}") int maxEntries,
            @Value("${slotwise.security.login-throttle.recognized-for:P14D}") Duration recognizedFor) {
        if (perPair < 1 || perClient < 1 || perAccount < 1 || window.isNegative() || window.isZero() || maxEntries < 10
                || recognizedFor.isNegative()) {
            throw new IllegalArgumentException("slotwise.security.login-throttle.*: limits must be positive, window > 0, max-entries >= 10, recognized-for >= 0");
        }
        this.clock = clock;
        this.windowMillis = window.toMillis();
        this.recognizedMillis = recognizedFor.toMillis();
        this.maxEntries = maxEntries;
        this.pairs = new Tracker("address+account", perPair);
        this.clients = new Tracker("address", perClient);
        this.accounts = new Tracker("account", perAccount);
        this.recognized = new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Long> eldest) {
                return size() > LoginThrottle.this.maxEntries;
            }
        };
    }

    /**
     * Counts one attempt, or refuses it. Call before the password is checked.
     *
     * @param account the normalized account identifier as typed (whether or not such an account exists)
     * @param client  the client address as seen by the servlet container
     */
    public synchronized Permit acquire(String account, String client) {
        long now = clock.millis();
        String pairKey = pairKey(account, client);
        boolean known = isRecognized(pairKey, now);
        long retry = Math.max(pairs.blockedFor(pairKey, now), clients.blockedFor(client, now));
        if (!known) {
            retry = Math.max(retry, accounts.blockedFor(account, now));
        }
        if (retry > 0) {
            return new Permit(false, Math.max(1, (retry + 999) / 1000));
        }
        pairs.count(pairKey, now);
        clients.count(client, now);
        if (!known) {
            accounts.count(account, now);
        }
        return Permit.ALLOWED;
    }

    /**
     * A successful sign-in: this client's counter for the account restarts, the attempt is given back to the address counter
     * (and to the account counter if it was counted there), and the address becomes recognized for the account.
     */
    public synchronized void succeeded(String account, String client) {
        long now = clock.millis();
        String pairKey = pairKey(account, client);
        boolean wasKnown = isRecognized(pairKey, now);
        pairs.forget(pairKey);
        clients.refund(client);
        if (!wasKnown) {
            accounts.refund(account); // only this attempt; guesses made by others stay counted
        }
        if (recognizedMillis > 0) {
            recognized.put(pairKey, now);
        }
    }

    /** Forgets everything. For tests. */
    public synchronized void reset() {
        pairs.clear();
        clients.clear();
        accounts.clear();
        recognized.clear();
    }

    /** Number of tracked keys across the three windows (bounded by 3 x max-entries). For tests. */
    synchronized int trackedKeys() {
        return pairs.size() + clients.size() + accounts.size();
    }

    /** Number of recognized address+account pairs (bounded by max-entries). For tests. */
    synchronized int recognizedPairs() {
        return recognized.size();
    }

    private static String pairKey(String account, String client) {
        return client + '\u0000' + account;
    }

    private boolean isRecognized(String pairKey, long now) {
        Long at = recognized.get(pairKey);
        if (at == null) {
            return false;
        }
        if (now - at >= recognizedMillis) {
            recognized.remove(pairKey);
            return false;
        }
        return true;
    }

    private final class Tracker {

        private final String scope;
        private final int limit;
        /** key to {windowStart, count}; access-ordered so the least recently used key comes first. */
        private final LinkedHashMap<String, long[]> states = new LinkedHashMap<>(16, 0.75f, true);

        Tracker(String scope, int limit) {
            this.scope = scope;
            this.limit = limit;
        }

        /** Milliseconds until the window of this key ends if it is exhausted, otherwise 0. Rolls an elapsed window over. */
        long blockedFor(String key, long now) {
            long[] state = states.get(key);
            if (state == null) {
                return 0;
            }
            long end = state[0] + windowMillis;
            if (now >= end) {
                states.remove(key);
                return 0;
            }
            return state[1] >= limit ? end - now : 0;
        }

        void count(String key, long now) {
            long[] state = states.computeIfAbsent(key, k -> new long[] { now, 0 });
            state[1]++;
            if (state[1] == limit) {
                log.warn("Sign-in throttling engaged for one {} (id {}) after {} attempts; further attempts are refused until the window ends",
                        scope, shortHash(key), limit);
            }
            if (states.size() > maxEntries) {
                evictOne(key, now);
            }
        }

        /**
         * Drops one entry to stay within the cap, looking at the oldest few: an ended window first, then the least recently used
         * entry that is not exhausted, and only if all of those are exhausted the least recently used one. The entry just counted is never dropped.
         */
        private void evictOne(String protectedKey, long now) {
            String lruNotExhausted = null;
            String lru = null;
            int scanned = 0;
            for (Iterator<Map.Entry<String, long[]>> it = states.entrySet().iterator(); it.hasNext() && scanned < EVICTION_SCAN; scanned++) {
                Map.Entry<String, long[]> entry = it.next();
                if (entry.getKey().equals(protectedKey)) {
                    continue;
                }
                long[] state = entry.getValue();
                if (now >= state[0] + windowMillis) {
                    it.remove();                       // a window that has already ended is worth nothing
                    return;
                }
                if (lru == null) {
                    lru = entry.getKey();
                }
                if (lruNotExhausted == null && state[1] < limit) {
                    lruNotExhausted = entry.getKey(); // blocked entries are the last to be forgotten
                }
            }
            String victim = lruNotExhausted != null ? lruNotExhausted : lru;
            if (victim != null) {
                states.remove(victim);
            }
        }

        void forget(String key) {
            states.remove(key);
        }

        void refund(String key) {
            long[] state = states.get(key);
            if (state != null && --state[1] <= 0) {
                states.remove(key);
            }
        }

        void clear() {
            states.clear();
        }

        int size() {
            return states.size();
        }
    }

    /** First eight hex digits of SHA-256: enough to tell two throttled keys apart in the log, not enough to recover a name or address. */
    private static String shortHash(String key) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 4);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
