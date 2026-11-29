package com.slotwise.security;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * The application reached directly (no trusted proxy configured, which is also the default of the dev and test
 * profiles): X-Forwarded-For is never believed, so a client cannot pick the address it is counted under.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "server.forward-headers-strategy=none")
class LoginThrottleDirectAccessIT extends ProxyThrottleSupport {

    @Test
    void rotatingTheForwardedForHeaderDoesNotGiveAFreshAllowance() throws Exception {
        for (int i = 1; i <= 5; i++) {
            assertThat(wrongLogin("victim@example.test", "198.51.100." + i)).as("attempt " + i).isEqualTo(401);
        }
        assertThat(wrongLogin("victim@example.test", "198.51.100.99")).as("a brand-new claimed address").isEqualTo(429);
        assertThat(wrongLogin("victim@example.test", null)).isEqualTo(429);
    }

    @Test
    void theWholeAddressIsStillLimitedAcrossAccountsWhateverTheHeaderClaims() throws Exception {
        for (int i = 1; i <= 30; i++) {
            assertThat(wrongLogin("user" + i + "@example.test", "203.0.113." + i)).isEqualTo(401);
        }
        assertThat(wrongLogin("user31@example.test", "203.0.113.200")).isEqualTo(429);
    }
}
