package com.slotwise.security;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * The documented topology: a TLS reverse proxy in front of the application. Here the test client plays the proxy (it connects
 * from loopback, which is configured as a trusted proxy), so the real client address comes from X-Forwarded-For.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "server.forward-headers-strategy=native",
        "server.tomcat.remoteip.internal-proxies=127\\.0\\.0\\.1|::1|0:0:0:0:0:0:0:1" })
class LoginThrottleTrustedProxyIT extends ProxyThrottleSupport {

    @Test
    void usersBehindTheProxyDoNotShareOneAddressWideAllowance() throws Exception {
        // 40 different people each fail once. If every request were counted under the proxy's address, the 31st would be refused.
        for (int i = 1; i <= 40; i++) {
            assertThat(wrongLogin("shared.account@example.test", "198.51.100." + i)).as("client " + i).isEqualTo(401);
        }
    }

    @Test
    void eachRealClientIsLimitedOnItsOwnAndOthersAreNotAffected() throws Exception {
        for (int i = 1; i <= 5; i++) {
            assertThat(wrongLogin("alice@example.test", "198.51.100.1")).isEqualTo(401);
        }
        assertThat(wrongLogin("alice@example.test", "198.51.100.1")).as("the guesser is stopped").isEqualTo(429);
        assertThat(wrongLogin("alice@example.test", "198.51.100.2")).as("another person behind the same proxy").isEqualTo(401);
    }

    @Test
    void aTrustedProxyThatTerminatesTlsMakesTheApplicationSendHsts() throws Exception {
        assertThat(responseHeader("/login", "Strict-Transport-Security", "X-Forwarded-Proto", "https"))
                .as("the request arrived over HTTPS at the proxy").startsWith("max-age=");
        assertThat(responseHeader("/login", "Strict-Transport-Security")).as("plain HTTP never gets HSTS").isNull();
    }

    @Test
    void addressesAClientPutAtTheLeftOfTheHeaderAreIgnored() throws Exception {
        // the proxy appends the address it saw (198.51.100.1, rightmost); the client tried to look like someone else
        for (int i = 1; i <= 5; i++) {
            assertThat(wrongLogin("alice@example.test", "6.6.6." + i + ", 198.51.100.1")).isEqualTo(401);
        }
        assertThat(wrongLogin("alice@example.test", "6.6.6.99, 198.51.100.1")).as("still counted under the real address").isEqualTo(429);
    }
}
