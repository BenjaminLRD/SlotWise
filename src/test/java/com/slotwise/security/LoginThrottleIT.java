package com.slotwise.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import com.slotwise.support.ApiIntegrationTest;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * The sign-in throttle through the real filter chain: the JSON endpoint and the browser form, one shared allowance,
 * generic responses, no effect on the account's owner, recovery, and a parallel burst that cannot slip past the limit.
 * (The window expiring is covered with a controllable clock in LoginThrottleTest.)
 */
class LoginThrottleIT extends ApiIntegrationTest {

    private static RequestPostProcessor from(String address) {
        return (MockHttpServletRequest request) -> {
            request.setRemoteAddr(address);
            return request;
        };
    }

    private int apiLogin(String email, String password, String address) throws Exception {
        return mvc.perform(post("/api/v1/auth/login").with(csrf()).with(from(address)).contentType("application/json")
                .content(json("email", email, "password", password))).andReturn().getResponse().getStatus();
    }

    private org.springframework.test.web.servlet.MvcResult formLogin(String email, String password, String address) throws Exception {
        return mvc.perform(post("/login").with(csrf()).with(from(address)).param("email", email).param("password", password)).andReturn();
    }

    // ---- the JSON endpoint ---------------------------------------------------------------------------

    @Test
    void theSixthAttemptFromOneAddressForOneAccountIsRefusedWith429AndRetryAfter() throws Exception {
        registerUser("alice@example.com");
        for (int i = 0; i < 5; i++) {
            assertThat(apiLogin("alice@example.com", "wrong-password-" + i, "10.0.0.1")).isEqualTo(401);
        }

        mvc.perform(post("/api/v1/auth/login").with(csrf()).with(from("10.0.0.1")).contentType("application/json")
                .content(json("email", "alice@example.com", "password", "wrong-again")))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.detail").value("Too many sign-in attempts. Please wait a few minutes and try again."));
    }

    @Test
    void theCorrectPasswordIsRefusedWhileBlockedButThePasswordIsNeverTested() throws Exception {
        registerUser("alice@example.com");
        for (int i = 0; i < 5; i++) {
            apiLogin("alice@example.com", "wrong-password-" + i, "10.0.0.1");
        }

        assertThat(apiLogin("alice@example.com", PASSWORD, "10.0.0.1")).as("a guesser who finally finds it is still refused").isEqualTo(429);
    }

    @Test
    void theAccountsOwnerOnAnotherAddressIsNotLockedOutByTheGuesser() throws Exception {
        registerUser("alice@example.com");
        for (int i = 0; i < 8; i++) {
            apiLogin("alice@example.com", "guess-" + i, "203.0.113.9");
        }
        assertThat(apiLogin("alice@example.com", "guess-final", "203.0.113.9")).isEqualTo(429);

        assertThat(apiLogin("alice@example.com", PASSWORD, "198.51.100.7")).as("the real owner, from a different address").isEqualTo(200);
    }

    @Test
    void aSuccessfulSignInResetsTheCountForThatAccount() throws Exception {
        registerUser("alice@example.com");
        for (int round = 0; round < 3; round++) {
            for (int i = 0; i < 4; i++) {
                assertThat(apiLogin("alice@example.com", "wrong-" + round + i, "10.0.0.1")).isEqualTo(401);
            }
            assertThat(apiLogin("alice@example.com", PASSWORD, "10.0.0.1")).as("round " + round).isEqualTo(200);
        }
    }

    @Test
    void existingAndNonExistingAccountsAreIndistinguishableIncludingWhenThrottled() throws Exception {
        registerUser("alice@example.com");
        List<String> existing = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        for (int i = 0; i < 7; i++) {
            existing.add(body(apiLoginResponse("alice@example.com", "wrong-" + i, "10.0.0.1")));
            missing.add(body(apiLoginResponse("nobody@example.com", "wrong-" + i, "10.0.0.2")));
        }
        assertThat(existing).as("same status sequence and same bodies for a real and an invented account").isEqualTo(missing);
        assertThat(existing.get(0)).startsWith("401 ").doesNotContain("alice").doesNotContain("nobody");
        assertThat(existing.get(5)).startsWith("429 ");
        assertThat(existing.get(6)).startsWith("429 ");
    }

    private org.springframework.mock.web.MockHttpServletResponse apiLoginResponse(String email, String password, String address) throws Exception {
        return mvc.perform(post("/api/v1/auth/login").with(csrf()).with(from(address)).contentType("application/json")
                .content(json("email", email, "password", password))).andReturn().getResponse();
    }

    private static String body(org.springframework.mock.web.MockHttpServletResponse response) throws Exception {
        return response.getStatus() + " " + response.getContentAsString();
    }

    @Test
    void emailCaseAndSpacingDoNotCreateFreshAllowances() throws Exception {
        registerUser("alice@example.com");
        String[] spellings = { "alice@example.com", "ALICE@example.com", " Alice@Example.com ", "alice@EXAMPLE.com", "AliCe@example.com" };
        for (String spelling : spellings) {
            assertThat(apiLogin(spelling, "wrong", "10.0.0.1")).isEqualTo(401);
        }
        assertThat(apiLogin("alice@example.com", "wrong", "10.0.0.1")).as("all spellings share one account").isEqualTo(429);
    }

    // ---- the browser form ----------------------------------------------------------------------------

    @Test
    void theBrowserFormIsThrottledToo() throws Exception {
        registerUser("alice@example.com");
        for (int i = 0; i < 5; i++) {
            var result = formLogin("alice@example.com", "wrong-" + i, "10.0.0.1");
            assertThat(result.getResponse().getRedirectedUrl()).isEqualTo("/login?error");
        }

        var refused = formLogin("alice@example.com", "wrong-again", "10.0.0.1");
        assertThat(refused.getResponse().getRedirectedUrl()).isEqualTo("/login?throttled");
        assertThat(refused.getResponse().getHeader("Retry-After")).isNotBlank();
        assertThat(formLogin("alice@example.com", PASSWORD, "10.0.0.1").getResponse().getRedirectedUrl())
                .as("the right password does not help while blocked").isEqualTo("/login?throttled");
        mvc.perform(get("/login").param("throttled", "")).andExpect(status().isOk())
                .andExpect(content().string(containsString("Too many sign-in attempts")));
        assertThat(formLogin("alice@example.com", PASSWORD, "198.51.100.7").getResponse().getRedirectedUrl())
                .as("another address signs in normally").isEqualTo("/dashboard");
    }

    @Test
    void bothEntryPointsShareTheSameAllowance() throws Exception {
        registerUser("alice@example.com");
        for (int i = 0; i < 3; i++) {
            assertThat(apiLogin("alice@example.com", "wrong-api-" + i, "10.0.0.1")).isEqualTo(401);
        }
        for (int i = 0; i < 2; i++) {
            assertThat(formLogin("alice@example.com", "wrong-form-" + i, "10.0.0.1").getResponse().getRedirectedUrl()).isEqualTo("/login?error");
        }

        assertThat(apiLogin("alice@example.com", "wrong", "10.0.0.1")).as("5 attempts used up between the two entry points").isEqualTo(429);
        assertThat(formLogin("alice@example.com", "wrong", "10.0.0.1").getResponse().getRedirectedUrl()).isEqualTo("/login?throttled");
    }

    // ---- other limits and abuse ------------------------------------------------------------------------

    @Test
    void oneAddressCannotSprayManyAccounts() throws Exception {
        for (int i = 0; i < 30; i++) {
            assertThat(apiLogin("user" + i + "@example.com", "guess", "203.0.113.9")).isEqualTo(401);
        }
        assertThat(apiLogin("user30@example.com", "guess", "203.0.113.9")).isEqualTo(429);
        assertThat(apiLogin("user31@example.com", "guess", "198.51.100.7")).as("other addresses are unaffected").isEqualTo(401);
    }

    @Test
    void guessingSpreadOverManyAddressesHitsTheAccountCeiling() throws Exception {
        registerUser("alice@example.com");
        for (int i = 0; i < 50; i++) {
            assertThat(apiLogin("alice@example.com", "guess-" + i, "192.0.2." + (i + 1))).isEqualTo(401);
        }
        assertThat(apiLogin("alice@example.com", "guess-final", "192.0.2.200")).isEqualTo(429);
    }

    @Test
    void theOwnerCannotBeDeniedFromTheirUsualAddressByGuessingSpreadOverManyAddresses() throws Exception {
        registerUser("alice@example.com");
        assertThat(apiLogin("alice@example.com", PASSWORD, "198.51.100.7")).as("the owner's usual address becomes recognized").isEqualTo(200);

        for (int i = 0; i < 50; i++) {
            assertThat(apiLogin("alice@example.com", "guess-" + i, "192.0.2." + (i + 1))).isEqualTo(401);
        }
        assertThat(apiLogin("alice@example.com", "guess-more", "192.0.2.200")).as("strangers hit the account ceiling").isEqualTo(429);

        assertThat(apiLogin("alice@example.com", PASSWORD, "198.51.100.7")).as("the recognized address still signs in").isEqualTo(200);
        assertThat(formLogin("alice@example.com", PASSWORD, "198.51.100.7").getResponse().getRedirectedUrl()).isEqualTo("/dashboard");
        assertThat(apiLogin("alice@example.com", PASSWORD, "203.0.113.50")).as("a brand-new address waits for the window to end").isEqualTo(429);
    }

    @Test
    void aForwardedForHeaderCannotChangeTheAddressTheAttemptIsCountedUnder() throws Exception {
        registerUser("alice@example.com");
        for (int i = 0; i < 5; i++) {
            mvc.perform(post("/api/v1/auth/login").with(csrf()).with(from("10.0.0.1")).header("X-Forwarded-For", "203.0.113." + i)
                    .contentType("application/json").content(json("email", "alice@example.com", "password", "wrong-" + i)))
                    .andExpect(status().isUnauthorized());
        }
        mvc.perform(post("/api/v1/auth/login").with(csrf()).with(from("10.0.0.1")).header("X-Forwarded-For", "203.0.113.99")
                .contentType("application/json").content(json("email", "alice@example.com", "password", "wrong")))
                .andExpect(status().isTooManyRequests());
    }

    @Test
    void anOversizedAccountNameCannotInflateTheThrottlesMemory() throws Exception {
        String huge = "a".repeat(200_000) + "@example.com";
        for (int i = 0; i < 3; i++) {
            assertThat(formLogin(huge + i, "x", "10.0.0." + i).getResponse().getRedirectedUrl()).isEqualTo("/login?error");
        }
        assertThat(loginThrottle.trackedKeys()).isLessThanOrEqualTo(9);
    }

    @Test
    void aParallelBurstOfGuessesCannotSlipPastTheLimit() throws Exception {
        registerUser("alice@example.com");
        int callers = 40;
        ExecutorService pool = Executors.newFixedThreadPool(callers);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Integer>> results = new ArrayList<>();
        for (int i = 0; i < callers; i++) {
            int index = i;
            Callable<Integer> attempt = () -> {
                go.await();
                return apiLogin("alice@example.com", "burst-guess-" + index, "10.0.0.1");
            };
            results.add(pool.submit(attempt));
        }
        go.countDown();
        List<Integer> codes = new ArrayList<>();
        for (Future<Integer> result : results) {
            codes.add(result.get());
        }
        pool.shutdown();

        assertThat(codes.stream().filter(c -> c == 401).count()).as("only the allowance of 5 reached the password check").isEqualTo(5);
        assertThat(codes.stream().filter(c -> c == 429).count()).isEqualTo(callers - 5);
        assertThat(codes).allMatch(c -> c == 401 || c == 429);
    }

    // ---- what is logged --------------------------------------------------------------------------------

    @Test
    void throttlingNeverWritesTheEmailAddressThePasswordOrTheClientAddressToTheLog() throws Exception {
        Logger root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        root.addAppender(appender);
        try {
            registerUser("private.person@example.com");
            for (int i = 0; i < 7; i++) {
                apiLogin("private.person@example.com", "Secret-Guess-" + i, "203.0.113.77");
            }
            formLogin("private.person@example.com", "Secret-Guess-form", "203.0.113.77");
        } finally {
            root.detachAppender(appender);
            appender.stop();
        }

        List<String> text = appender.list.stream().map(e -> e.getFormattedMessage()).toList();
        assertThat(text).anyMatch(line -> line.contains("Sign-in throttling engaged"));
        assertThat(String.join("\n", text)).doesNotContain("private.person").doesNotContain("Secret-Guess").doesNotContain("203.0.113.77")
                .doesNotContain(PASSWORD);
    }
}
