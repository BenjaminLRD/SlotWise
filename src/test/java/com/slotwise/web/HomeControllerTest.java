package com.slotwise.web;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.slotwise.identity.UserRepository;
import com.slotwise.security.LoginThrottle;
import com.slotwise.security.SecurityConfig;

/** Web-layer slice test: no database or Docker required. */
@WebMvcTest(HomeController.class)
@Import(SecurityConfig.class)
class HomeControllerTest {

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private UserRepository userRepository; // needed by the security configuration's account filter

    @MockitoBean
    private LoginThrottle loginThrottle; // needed by the security configuration's authentication manager (no sign-in happens in this slice)

    @Test
    void landingPageIsPublicAndListsModules() throws Exception {
        mvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(view().name("index"))
                .andExpect(model().attributeExists("modules", "version"))
                .andExpect(content().string(containsString("SlotWise")))
                .andExpect(content().string(containsString("Reservation")));
    }

    @Test
    void decorativePhotographsAreOptionalAndTheNavigationKnowsTheCurrentPath() throws Exception {
        mvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(model().attributeExists("campusPhotos", "currentPath"))
                .andExpect(model().attribute("currentPath", "/"));
    }

    @Test
    void bootstrapIsServedFromTheClasspath() throws Exception {
        mvc.perform(get("/webjars/bootstrap/css/bootstrap.min.css")).andExpect(status().isOk());
        mvc.perform(get("/css/slotwise.css")).andExpect(status().isOk());
    }

    @Test
    void protectedBrowserRoutesRedirectAnonymousUsersToLogin() throws Exception {
        mvc.perform(get("/admin"))
                .andExpect(status().is3xxRedirection())
                .andExpect(header().string("Location", containsString("/login")));
    }

    @Test
    void stateChangingRequestsWithoutCsrfTokenAreRejected() throws Exception {
        mvc.perform(post("/")).andExpect(status().isForbidden());
    }

    @Test
    void stateChangingRequestsWithCsrfTokenPassTheCsrfCheck() throws Exception {
        // POST / has no handler, so reaching MVC (405) proves the CSRF filter accepted the token.
        mvc.perform(post("/").with(csrf())).andExpect(status().is(org.hamcrest.Matchers.not(403)));
    }
}
