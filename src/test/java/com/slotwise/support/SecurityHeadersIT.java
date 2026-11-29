package com.slotwise.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

/** Response security headers on public pages, authenticated pages, the API and error responses. */
class SecurityHeadersIT extends ApiIntegrationTest {

    @Test
    void publicPagesCarryTheSecurityHeaders() throws Exception {
        for (String path : new String[] { "/", "/login", "/register", "/actuator/health", "/api/v1/auth/csrf" }) {
            MvcResult result = mvc.perform(get(path)).andExpect(status().isOk())
                    .andExpect(header().string("Content-Security-Policy", containsString("script-src 'self'")))
                    .andExpect(header().string("Content-Security-Policy", containsString("frame-ancestors 'none'")))
                    .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                    .andExpect(header().string("X-Frame-Options", "DENY"))
                    .andExpect(header().string("Referrer-Policy", "strict-origin-when-cross-origin"))
                    .andExpect(header().string("Permissions-Policy", containsString("camera=()")))
                    .andReturn();
            assertThat(result.getResponse().getHeader("Content-Security-Policy")).as(path)
                    .doesNotContain("script-src 'self' 'unsafe-inline'").doesNotContain("unsafe-eval");
        }
    }

    @Test
    void authenticatedPagesAreNeverCachedAndAlsoCarryThePolicy() throws Exception {
        registerUser("headers@example.com");
        var session = login("headers@example.com");
        mvc.perform(get("/dashboard").session(session)).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(header().string("Content-Security-Policy", containsString("default-src 'self'")));
    }

    @Test
    void errorAndRedirectResponsesCarryThePolicyToo() throws Exception {
        mvc.perform(get("/no-such-page")).andExpect(header().string("Content-Security-Policy", containsString("default-src 'self'")));
        mvc.perform(get("/dashboard")).andExpect(status().is3xxRedirection())
                .andExpect(header().string("X-Content-Type-Options", "nosniff"));
    }
}
