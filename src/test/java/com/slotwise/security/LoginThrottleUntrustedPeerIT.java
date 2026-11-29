package com.slotwise.security;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Forwarded-header handling is switched on (as in production) but the peer that connects is NOT one of the trusted proxies:
 * a client that reaches the application directly and sends X-Forwarded-For must not be able to choose its address.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "server.forward-headers-strategy=native",
        "server.tomcat.remoteip.internal-proxies=203\\.0\\.113\\.1" })
class LoginThrottleUntrustedPeerIT extends ProxyThrottleSupport {

    @Test
    void aSpoofedForwardedForHeaderFromAnUntrustedPeerIsIgnored() throws Exception {
        for (int i = 1; i <= 5; i++) {
            assertThat(wrongLogin("victim@example.test", "198.51.100." + i)).isEqualTo(401);
        }
        assertThat(wrongLogin("victim@example.test", "198.51.100.77")).as("spoofing does not reset the count").isEqualTo(429);
    }

    @Test
    void anUntrustedPeerCannotMakeTheApplicationBelieveTheRequestWasHttps() throws Exception {
        assertThat(responseHeader("/login", "Strict-Transport-Security", "X-Forwarded-Proto", "https")).isNull();
    }

    @Test
    void theAddressWideLimitStillAppliesToTheRealPeer() throws Exception {
        for (int i = 1; i <= 30; i++) {
            assertThat(wrongLogin("user" + i + "@example.test", "192.0.2." + i)).isEqualTo(401);
        }
        assertThat(wrongLogin("user31@example.test", "192.0.2.250")).isEqualTo(429);
    }
}
