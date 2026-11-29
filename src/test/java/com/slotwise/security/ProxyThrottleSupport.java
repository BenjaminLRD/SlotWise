package com.slotwise.security;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;

import com.slotwise.support.AbstractIntegrationTest;

/**
 * Real HTTP against the embedded server: Tomcat's trusted-proxy handling (the RemoteIpValve) only exists in a real
 * servlet container, so MockMvc cannot show which client address the sign-in throttle really counts. The test client
 * always connects from the loopback address; what differs between the concrete classes is whether that peer is a
 * trusted proxy, and so whether the X-Forwarded-For header it sends is believed.
 */
abstract class ProxyThrottleSupport extends AbstractIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    protected LoginThrottle throttle;

    @BeforeEach
    void freshThrottle() {
        throttle.reset();
    }

    /** The value of one response header of GET path (null when absent), sending the given request headers (name, value, name, value...). */
    protected String responseHeader(String path, String name, String... requestHeaders) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).GET();
        for (int i = 0; i + 1 < requestHeaders.length; i += 2) {
            request.header(requestHeaders[i], requestHeaders[i + 1]);
        }
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.discarding()).headers().firstValue(name).orElse(null);
    }

    /** One wrong-password sign-in through the JSON endpoint, optionally with an X-Forwarded-For header; returns the HTTP status. */
    protected int wrongLogin(String account, String forwardedFor) throws Exception {
        HttpClient client = HttpClient.newBuilder().cookieHandler(new java.net.CookieManager()).connectTimeout(Duration.ofSeconds(5)).build();
        String csrf = client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/auth/csrf")).GET().build(),
                HttpResponse.BodyHandlers.ofString()).body();
        Matcher token = Pattern.compile("\"token\":\"([^\"]+)\"").matcher(csrf);
        if (!token.find()) {
            throw new IllegalStateException("no CSRF token in " + csrf);
        }
        HttpRequest.Builder login = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/auth/login"))
                .header("Content-Type", "application/json").header("X-CSRF-TOKEN", token.group(1))
                .POST(HttpRequest.BodyPublishers.ofString("{\"email\":\"" + account + "\",\"password\":\"definitely-wrong-password\"}"));
        if (forwardedFor != null) {
            login.header("X-Forwarded-For", forwardedFor);
        }
        return client.send(login.build(), HttpResponse.BodyHandlers.discarding()).statusCode();
    }
}
