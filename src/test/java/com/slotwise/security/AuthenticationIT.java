package com.slotwise.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MvcResult;

import com.slotwise.identity.User;
import com.slotwise.identity.UserStatus;
import com.slotwise.support.ApiIntegrationTest;

class AuthenticationIT extends ApiIntegrationTest {

    private static final String REGISTER = "/api/v1/auth/register";

    @Test
    void registrationCreatesAnActiveAccountAndNeverReturnsPasswordData() throws Exception {
        MvcResult result = mvc.perform(post(REGISTER).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(json("fullName", "Alice Doe", "email", "  Alice@Example.COM ", "password", PASSWORD)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.email").value("alice@example.com"))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(jsonPath("$.passwordHash").doesNotExist())
                .andReturn();

        assertThat(result.getResponse().getContentAsString()).doesNotContain(PASSWORD).doesNotContain("$2");
        Integer rows = jdbc.queryForObject("select count(*) from users where email = 'alice@example.com'", Integer.class);
        assertThat(rows).isEqualTo(1);
    }

    @Test
    void passwordIsPersistedAsABcryptHashNeverPlaintext() throws Exception {
        registerUser("alice@example.com");

        String stored = jdbc.queryForObject("select password_hash from users where email = 'alice@example.com'",
                String.class);
        assertThat(stored).startsWith("{bcrypt}$2").doesNotContain(PASSWORD);
        Integer timestamps = jdbc.queryForObject(
                "select count(*) from users where created_at is not null and updated_at is not null", Integer.class);
        assertThat(timestamps).isEqualTo(1);
    }

    @Test
    void duplicateEmailIsRejectedEvenWhenCaseOrWhitespaceDiffers() throws Exception {
        registerUser("alice@example.com");

        mvc.perform(post(REGISTER).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(json("fullName", "Mallory", "email", " ALICE@example.com ", "password", PASSWORD)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(not(containsString("alice"))));
        assertThat(jdbc.queryForObject("select count(*) from users", Integer.class)).isEqualTo(1);
    }

    @Test
    void invalidRegistrationReturnsFieldLevelErrors() throws Exception {
        mvc.perform(post(REGISTER).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(json("fullName", "", "email", "not-an-email", "password", "short")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.fullName").exists())
                .andExpect(jsonPath("$.errors.email").exists())
                .andExpect(jsonPath("$.errors.password").exists());
    }

    @Test
    void malformedJsonIsABadRequestWithoutInternals() throws Exception {
        mvc.perform(post(REGISTER).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{not json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.trace").doesNotExist());
    }

    @Test
    void registrationCannotSetStatusOrIdThroughExtraFields() throws Exception {
        mvc.perform(post(REGISTER).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"fullName\":\"A\",\"email\":\"a@example.com\",\"password\":\"" + PASSWORD
                        + "\",\"status\":\"DISABLED\",\"id\":\"" + UUID.randomUUID() + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("ACTIVE"));
    }

    @Test
    void successfulLoginEstablishesASessionThatAuthenticatesLaterRequests() throws Exception {
        registerUser("alice@example.com");

        MockHttpSession session = login("  ALICE@example.com");

        getAs(session, "/api/v1/users/me").andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("alice@example.com"));
    }

    @Test
    void loginRegeneratesTheSessionIdToPreventFixation() throws Exception {
        registerUser("alice@example.com");
        MockHttpSession attackerKnownSession = new MockHttpSession();
        attackerKnownSession.setAttribute("planted", "value");
        String idBefore = attackerKnownSession.getId();

        // The browser presents the (attacker-planted) session id, as a real cookie would.
        mvc.perform(post("/api/v1/auth/login").session(attackerKnownSession).with(csrf())
                .with(request -> {
                    request.setRequestedSessionId(idBefore);
                    return request;
                })
                .contentType(MediaType.APPLICATION_JSON)
                .content(json("email", "alice@example.com", "password", PASSWORD)))
                .andExpect(status().isOk());

        assertThat(attackerKnownSession.getId()).isNotEqualTo(idBefore);
    }

    @Test
    void failedLoginsGiveOneGenericAnswerForUnknownUserAndWrongPassword() throws Exception {
        registerUser("alice@example.com");

        String wrongPassword = mvc.perform(post("/api/v1/auth/login").with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(json("email", "alice@example.com", "password", "definitely-wrong")))
                .andExpect(status().isUnauthorized()).andReturn().getResponse().getContentAsString();
        String unknownUser = mvc.perform(post("/api/v1/auth/login").with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(json("email", "nobody@example.com", "password", PASSWORD)))
                .andExpect(status().isUnauthorized()).andReturn().getResponse().getContentAsString();

        assertThat(wrongPassword).isEqualTo(unknownUser);
    }

    @Test
    void disabledAccountsCannotSignInAndGetTheSameGenericAnswer() throws Exception {
        UUID id = registerUser("alice@example.com");
        disable(id);

        mvc.perform(post("/api/v1/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(json("email", "alice@example.com", "password", PASSWORD)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.detail").value("Invalid email or password."));
    }

    @Test
    void logoutInvalidatesTheSession() throws Exception {
        registerUser("alice@example.com");
        MockHttpSession session = login("alice@example.com");
        getAs(session, "/api/v1/users/me").andExpect(status().isOk());

        mvc.perform(post("/api/v1/auth/logout").session(session).with(csrf())).andExpect(status().isNoContent());

        assertThat(session.isInvalid()).isTrue();
        getAs(session, "/api/v1/users/me").andExpect(status().isUnauthorized());
    }

    @Test
    void accountDisabledAfterLoginLosesItsSessionOnTheNextRequest() throws Exception {
        UUID id = registerUser("alice@example.com");
        MockHttpSession session = login("alice@example.com");
        getAs(session, "/api/v1/users/me").andExpect(status().isOk());

        disable(id);

        getAs(session, "/api/v1/users/me").andExpect(status().isUnauthorized());
    }

    @Test
    void loginWithoutCsrfTokenIsRejected() throws Exception {
        registerUser("alice@example.com");

        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(json("email", "alice@example.com", "password", PASSWORD)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.detail").exists());
    }

    @Test
    void csrfTokenCanBeFetchedAndUsedByApiClients() throws Exception {
        registerUser("alice@example.com");
        MockHttpSession session = new MockHttpSession();

        MvcResult result = mvc.perform(get("/api/v1/auth/csrf").session(session)).andExpect(status().isOk())
                .andExpect(jsonPath("$.headerName").value("X-CSRF-TOKEN")).andReturn();
        String token = com.jayway.jsonpath.JsonPath.read(result.getResponse().getContentAsString(), "$.token");

        mvc.perform(post("/api/v1/auth/login").session(session).header("X-CSRF-TOKEN", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json("email", "alice@example.com", "password", PASSWORD)))
                .andExpect(status().isOk());
    }

    @Test
    void unauthenticatedApiRequestsGet401AndBrowserRoutesRedirectToLogin() throws Exception {
        mvc.perform(get("/api/v1/users/me")).andExpect(status().isUnauthorized())
                .andExpect(header().string("Content-Type", containsString("problem+json")));
        mvc.perform(get("/api/v1/organizations")).andExpect(status().isUnauthorized());
        mvc.perform(get("/dashboard")).andExpect(status().is3xxRedirection())
                .andExpect(header().string("Location", containsString("/login")));
    }

    @Test
    void sessionCookieIsHttpOnlyAndNamedAsConfigured() throws Exception {
        registerUser("alice@example.com");

        // MockMvc does not emit Set-Cookie; the effective container configuration is asserted instead.
        assertThat(env("server.servlet.session.cookie.name")).isEqualTo("SLOTWISE_SESSION");
        assertThat(env("server.servlet.session.cookie.http-only")).isEqualTo("true");
        assertThat(env("server.servlet.session.timeout")).isEqualTo("30m");
    }

    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.core.env.Environment environment;

    private String env(String key) {
        return environment.getProperty(key);
    }

    private void disable(UUID userId) {
        User user = userRepository.findById(userId).orElseThrow();
        user.changeStatus(UserStatus.DISABLED);
        userRepository.saveAndFlush(user);
    }
}
