package com.slotwise.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MvcResult;

import com.slotwise.organization.Role;
import com.slotwise.support.ApiIntegrationTest;

/** Browser workflows: form posts, redirects, CSRF, rendered pages and server-side authorization of pages. */
class WebFlowIT extends ApiIntegrationTest {

    private MockHttpSession formLogin(String email) throws Exception {
        MvcResult result = mvc.perform(post("/login").with(csrf()).param("email", email).param("password", PASSWORD))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/dashboard")).andReturn();
        return (MockHttpSession) result.getRequest().getSession(false);
    }

    @Test
    void publicPagesRender() throws Exception {
        mvc.perform(get("/login")).andExpect(status().isOk()).andExpect(content().string(containsString("Sign in")));
        mvc.perform(get("/register")).andExpect(status().isOk()).andExpect(content().string(containsString("Create your account")));
    }

    @Test
    void registrationFormRequiresACsrfToken() throws Exception {
        mvc.perform(post("/register").param("fullName", "Alice").param("email", "alice@example.com")
                .param("password", PASSWORD)).andExpect(status().isForbidden());

        assertThat(jdbc.queryForObject("select count(*) from users", Integer.class)).isZero();
    }

    @Test
    void registrationFormCreatesTheAccountAndRedirectsToLogin() throws Exception {
        mvc.perform(post("/register").with(csrf()).param("fullName", "Alice").param("email", "Alice@Example.com")
                .param("password", PASSWORD)).andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login?registered"));

        assertThat(jdbc.queryForObject("select count(*) from users where email = 'alice@example.com'", Integer.class))
                .isEqualTo(1);
    }

    @Test
    void registrationFormShowsValidationErrorsAndKeepsThePasswordOutOfThePage() throws Exception {
        mvc.perform(post("/register").with(csrf()).param("fullName", "").param("email", "bad")
                .param("password", "short-pw")).andExpect(status().isOk()).andExpect(view().name("register"))
                .andExpect(content().string(containsString("is-invalid")))
                .andExpect(content().string(not(containsString("short-pw"))));
    }

    @Test
    void duplicateRegistrationShowsAGenericMessage() throws Exception {
        registerUser("alice@example.com");

        mvc.perform(post("/register").with(csrf()).param("fullName", "Other").param("email", "alice@example.com")
                .param("password", PASSWORD)).andExpect(status().isOk()).andExpect(view().name("register"))
                .andExpect(content().string(containsString("Registration could not be completed")))
                .andExpect(content().string(not(containsString("already registered"))));
    }

    @Test
    void formLoginWorksAndFailureIsGeneric() throws Exception {
        registerUser("alice@example.com");

        mvc.perform(post("/login").with(csrf()).param("email", "alice@example.com").param("password", "wrong-password"))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/login?error"));
        mvc.perform(post("/login").with(csrf()).param("email", "nobody@example.com").param("password", PASSWORD))
                .andExpect(redirectedUrl("/login?error"));
        mvc.perform(post("/login").param("email", "alice@example.com").param("password", PASSWORD))
                .andExpect(status().isForbidden());

        MockHttpSession session = formLogin("alice@example.com");
        mvc.perform(get("/dashboard").session(session)).andExpect(status().isOk())
                .andExpect(content().string(containsString("User alice@example.com")));
    }

    @Test
    void formLogoutEndsTheSession() throws Exception {
        registerUser("alice@example.com");
        MockHttpSession session = formLogin("alice@example.com");

        mvc.perform(post("/logout").session(session)).andExpect(status().isForbidden()); // no CSRF token
        mvc.perform(post("/logout").session(session).with(csrf())).andExpect(redirectedUrl("/login?logout"));

        assertThat(session.isInvalid()).isTrue();
        mvc.perform(get("/dashboard").session(session)).andExpect(status().is3xxRedirection())
                .andExpect(header().string("Location", containsString("/login")));
    }

    @Test
    void userCreatesAnOrganizationThroughTheFormAndBecomesItsAdministrator() throws Exception {
        UUID alice = registerUser("alice@example.com");
        MockHttpSession session = formLogin("alice@example.com");

        MvcResult created = mvc.perform(post("/organizations").session(session).with(csrf()).param("name", "North Labs")
                .param("slug", "north-labs").param("description", "Computing labs"))
                .andExpect(status().is3xxRedirection()).andExpect(flash().attributeExists("success")).andReturn();

        String location = created.getResponse().getRedirectedUrl();
        mvc.perform(get(location).session(session)).andExpect(status().isOk())
                .andExpect(content().string(containsString("North Labs")))
                .andExpect(content().string(containsString("Manage members")));
        assertThat(jdbc.queryForObject("select role from organization_members where user_id = ?", String.class, alice))
                .isEqualTo("ADMIN");

        mvc.perform(post("/organizations").session(session).with(csrf()).param("name", "Again").param("slug", "north-labs"))
                .andExpect(status().isOk()).andExpect(view().name("organization-new"))
                .andExpect(content().string(containsString("already taken")));
    }

    @Test
    void memberManagementPageIsAdminOnlyOnTheServer() throws Exception {
        UUID alice = registerUser("alice@example.com");
        UUID dave = registerUser("dave@example.com");
        UUID org = createOrganization(alice, "org-a");
        addMember(org, dave, Role.USER);
        MockHttpSession aliceSession = formLogin("alice@example.com");
        MockHttpSession daveSession = formLogin("dave@example.com");
        String membersUrl = "/organizations/" + org + "/members";

        mvc.perform(get(membersUrl).session(aliceSession)).andExpect(status().isOk())
                .andExpect(content().string(containsString("dave@example.com")));
        // The link is hidden for ordinary members, and the endpoints refuse them regardless of the UI.
        mvc.perform(get("/organizations/" + org).session(daveSession)).andExpect(status().isOk())
                .andExpect(content().string(not(containsString("Manage members"))));
        mvc.perform(get(membersUrl).session(daveSession)).andExpect(status().isForbidden())
                .andExpect(content().string(containsString("not allowed")));
        mvc.perform(post(membersUrl + "/" + dave + "/role").session(daveSession).with(csrf()).param("role", "ADMIN"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/organizations/" + org).session(daveSession).with(csrf()).param("name", "Hacked"))
                .andExpect(status().isForbidden());

        assertThat(jdbc.queryForObject("select role from organization_members where user_id = ?", String.class, dave))
                .isEqualTo("USER");
    }

    @Test
    void adminChangesRolesThroughFormsAndSeesBusinessRuleErrors() throws Exception {
        UUID alice = registerUser("alice@example.com");
        UUID dave = registerUser("dave@example.com");
        UUID org = createOrganization(alice, "org-a");
        addMember(org, dave, Role.USER);
        MockHttpSession session = formLogin("alice@example.com");
        String membersUrl = "/organizations/" + org + "/members";

        mvc.perform(post(membersUrl + "/" + dave + "/role").session(session).with(csrf()).param("role", "RESOURCE_MANAGER"))
                .andExpect(redirectedUrl(membersUrl)).andExpect(flash().attributeExists("success"));
        mvc.perform(post(membersUrl + "/" + dave + "/status").session(session).with(csrf()).param("status", "INACTIVE"))
                .andExpect(flash().attributeExists("success"));
        mvc.perform(post(membersUrl + "/" + alice + "/remove").session(session).with(csrf()))
                .andExpect(redirectedUrl(membersUrl)).andExpect(flash().attributeExists("error"));

        assertThat(jdbc.queryForObject("select role || '/' || status from organization_members where user_id = ?",
                String.class, dave)).isEqualTo("RESOURCE_MANAGER/INACTIVE");
        assertThat(memberRepository.existsByOrganizationIdAndUserId(org, alice)).isTrue();
    }

    @Test
    void profilePageShowsMembershipsAndChangesThePassword() throws Exception {
        UUID alice = registerUser("alice@example.com");
        createOrganization(alice, "org-a");
        MockHttpSession session = formLogin("alice@example.com");

        mvc.perform(get("/profile").session(session)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Org org-a")));
        mvc.perform(post("/profile/password").session(session).with(csrf()).param("currentPassword", "wrong-one-here")
                .param("newPassword", "another-long-password")).andExpect(status().isOk())
                .andExpect(content().string(containsString("current password is incorrect")));
        mvc.perform(post("/profile/password").session(session).with(csrf()).param("currentPassword", PASSWORD)
                .param("newPassword", "another-long-password")).andExpect(redirectedUrl("/profile"))
                .andExpect(flash().attributeExists("success"));
        mvc.perform(post("/profile").session(session).with(csrf()).param("fullName", "Alice B"))
                .andExpect(redirectedUrl("/profile"));
    }

    @Test
    void unknownPagesGiveAFriendlyErrorForSignedInUsers() throws Exception {
        registerUser("alice@example.com");
        MockHttpSession session = formLogin("alice@example.com");
        UUID unknownOrg = UUID.randomUUID();

        // Not a member of this (nonexistent) organization: denied exactly like a real foreign one.
        mvc.perform(get("/organizations/" + unknownOrg).session(session)).andExpect(status().isForbidden())
                .andExpect(view().name("error")).andExpect(content().string(not(containsString("Exception"))));
    }
}
