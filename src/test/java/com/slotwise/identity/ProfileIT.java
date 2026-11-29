package com.slotwise.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;

import com.slotwise.support.ApiIntegrationTest;

class ProfileIT extends ApiIntegrationTest {

    private static final String ME = "/api/v1/users/me";

    @Test
    void profileShowsTheCallerWithoutAnyPasswordData() throws Exception {
        registerUser("alice@example.com");
        MockHttpSession session = login("alice@example.com");

        getAs(session, ME).andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("alice@example.com"))
                .andExpect(jsonPath("$.createdAt").exists())
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(content().string(not(containsString("$2"))))
                .andExpect(content().string(not(containsString("bcrypt"))));
    }

    @Test
    void onlyThePermittedFieldIsUpdatedAndTheTimestampAdvances() throws Exception {
        UUID alice = registerUser("alice@example.com");
        MockHttpSession session = login("alice@example.com");
        String hashBefore = hash(alice);

        patchAs(session, ME, "{\"fullName\":\"  Alice Renamed \",\"email\":\"evil@example.com\","
                + "\"status\":\"DISABLED\",\"passwordHash\":\"x\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fullName").value("Alice Renamed"))
                .andExpect(jsonPath("$.email").value("alice@example.com"))
                .andExpect(jsonPath("$.status").value("ACTIVE"));

        assertThat(hash(alice)).isEqualTo(hashBefore);
        assertThat(jdbc.queryForObject("select updated_at > created_at from users where id = ?", Boolean.class, alice))
                .isTrue();
        patchAs(session, ME, "{\"fullName\":\"   \"}").andExpect(status().isBadRequest());
    }

    @Test
    void changingThePasswordRequiresTheCurrentPasswordAndReplacesTheHash() throws Exception {
        UUID alice = registerUser("alice@example.com");
        MockHttpSession session = login("alice@example.com");
        String hashBefore = hash(alice);
        String changeUrl = ME + "/change-password";

        postAs(session, changeUrl, json("currentPassword", "not-my-password", "newPassword", "brand-new-password-1"))
                .andExpect(status().isUnprocessableEntity());
        assertThat(hash(alice)).isEqualTo(hashBefore);

        postAs(session, changeUrl, json("currentPassword", PASSWORD, "newPassword", "short"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors.newPassword").exists());
        postAs(session, changeUrl, json("currentPassword", PASSWORD, "newPassword", PASSWORD))
                .andExpect(status().isUnprocessableEntity());

        postAs(session, changeUrl, json("currentPassword", PASSWORD, "newPassword", "brand-new-password-1"))
                .andExpect(status().isNoContent()).andExpect(content().string(""));
        assertThat(hash(alice)).isNotEqualTo(hashBefore).startsWith("{bcrypt}$2");

        // Old password no longer works, new one does.
        mvc.perform(post("/api/v1/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(json("email", "alice@example.com", "password", PASSWORD))).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(json("email", "alice@example.com", "password", "brand-new-password-1")))
                .andExpect(status().isOk());
    }

    @Test
    void passwordChangeAffectsOnlyTheCaller() throws Exception {
        registerUser("alice@example.com");
        UUID bob = registerUser("bob@example.com");
        String bobHash = hash(bob);
        MockHttpSession alice = login("alice@example.com");

        postAs(alice, ME + "/change-password", json("currentPassword", PASSWORD, "newPassword", "brand-new-password-1"))
                .andExpect(status().isNoContent());

        assertThat(hash(bob)).isEqualTo(bobHash);
    }

    private String hash(UUID userId) {
        return jdbc.queryForObject("select password_hash from users where id = ?", String.class, userId);
    }
}
