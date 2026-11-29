package com.slotwise.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;

import com.slotwise.identity.UserStatus;
import com.slotwise.support.ApiIntegrationTest;

/**
 * A session must not outlive the credentials it was created with. Changing the password ends the user's OTHER
 * sessions (a stolen or forgotten session stops working) while the session that made the change keeps working;
 * disabling the account ends all of them.
 */
class SessionRevocationIT extends ApiIntegrationTest {

    private static final String ME = "/api/v1/users/me";

    @Test
    void changingThePasswordThroughTheApiEndsTheOtherSessionsButNotTheCurrentOne() throws Exception {
        registerUser("alice@example.com");
        MockHttpSession laptop = login("alice@example.com");
        MockHttpSession phone = login("alice@example.com");
        mvc.perform(get(ME).session(phone)).andExpect(status().isOk());

        mvc.perform(post(ME + "/change-password").session(laptop).with(csrf()).contentType("application/json")
                .content(json("currentPassword", PASSWORD, "newPassword", "brand-new-password-1")))
                .andExpect(status().isNoContent());

        mvc.perform(get(ME).session(laptop)).andExpect(status().isOk());                 // the session that changed it continues
        mvc.perform(get(ME).session(phone)).andExpect(status().isUnauthorized());         // every other session is gone
        mvc.perform(post("/api/v1/auth/login").with(csrf()).contentType("application/json")
                .content(json("email", "alice@example.com", "password", "brand-new-password-1"))).andExpect(status().isOk());
        mvc.perform(post("/api/v1/auth/login").with(csrf()).contentType("application/json")
                .content(json("email", "alice@example.com", "password", PASSWORD))).andExpect(status().isUnauthorized());
    }

    @Test
    void theSessionThatChangedThePasswordGetsANewSessionId() throws Exception {
        registerUser("alice@example.com");
        MockHttpSession session = login("alice@example.com");
        String before = session.getId();

        mvc.perform(post(ME + "/change-password").session(session).with(csrf()).contentType("application/json")
                .content(json("currentPassword", PASSWORD, "newPassword", "brand-new-password-1"))).andExpect(status().isNoContent());

        assertThat(session.getId()).as("the session id is rotated when credentials change").isNotEqualTo(before);
        mvc.perform(get(ME).session(session)).andExpect(status().isOk());
    }

    @Test
    void changingThePasswordInTheBrowserEndsOtherSessionsAndKeepsTheCurrentOne() throws Exception {
        registerUser("alice@example.com");
        MockHttpSession laptop = login("alice@example.com");
        MockHttpSession phone = login("alice@example.com");
        mvc.perform(get("/profile").session(phone)).andExpect(status().isOk());

        mvc.perform(post("/profile/password").session(laptop).with(csrf()).param("currentPassword", PASSWORD)
                .param("newPassword", "another-long-password")).andExpect(status().is3xxRedirection())
                .andExpect(header().string("Location", "/profile"));

        mvc.perform(get("/profile").session(laptop)).andExpect(status().isOk()).andExpect(content().string(containsString("Password changed.")));
        mvc.perform(get("/profile").session(phone)).andExpect(status().is3xxRedirection())
                .andExpect(header().string("Location", containsString("/login")));
    }

    @Test
    void aFailedPasswordChangeLeavesEverySessionAlone() throws Exception {
        registerUser("alice@example.com");
        MockHttpSession laptop = login("alice@example.com");
        MockHttpSession phone = login("alice@example.com");

        mvc.perform(post(ME + "/change-password").session(laptop).with(csrf()).contentType("application/json")
                .content(json("currentPassword", "not-the-password", "newPassword", "brand-new-password-1")))
                .andExpect(status().isUnprocessableEntity());

        mvc.perform(get(ME).session(laptop)).andExpect(status().isOk());
        mvc.perform(get(ME).session(phone)).andExpect(status().isOk());
    }

    @Test
    void disablingTheAccountEndsEverySession() throws Exception {
        UUID alice = registerUser("alice@example.com");
        MockHttpSession laptop = login("alice@example.com");
        MockHttpSession phone = login("alice@example.com");

        jdbc.update("update users set status = ? where id = ?", UserStatus.DISABLED.name(), alice);

        mvc.perform(get(ME).session(laptop)).andExpect(status().isUnauthorized());
        mvc.perform(get(ME).session(phone)).andExpect(status().isUnauthorized());
    }

}
