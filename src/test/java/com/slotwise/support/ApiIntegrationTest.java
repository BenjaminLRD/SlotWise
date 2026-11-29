package com.slotwise.support;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.slotwise.identity.UserRepository;
import com.slotwise.identity.UserService;
import com.slotwise.identity.dto.RegisterRequest;
import com.slotwise.organization.OrganizationMember;
import com.slotwise.organization.OrganizationMemberRepository;
import com.slotwise.organization.OrganizationRepository;
import com.slotwise.organization.OrganizationService;
import com.slotwise.organization.Role;
import com.slotwise.organization.dto.CreateOrganizationRequest;

/**
 * Base for tests that drive the real HTTP stack (security filter chain, method security, services,
 * PostgreSQL). Fixtures are created through the services/repositories; behaviour under test goes through
 * MockMvc with real sessions. The database is emptied before every test.
 */
@AutoConfigureMockMvc
public abstract class ApiIntegrationTest extends AbstractIntegrationTest {

    protected static final String PASSWORD = "correct-horse-battery";

    @Autowired
    protected MockMvc mvc;
    @Autowired
    protected com.slotwise.security.LoginThrottle loginThrottle;
    @Autowired
    protected JdbcTemplate jdbc;
    @Autowired
    protected UserService userService;
    @Autowired
    protected UserRepository userRepository;
    @Autowired
    protected OrganizationService organizationService;
    @Autowired
    protected OrganizationRepository organizationRepository;
    @Autowired
    protected OrganizationMemberRepository memberRepository;

    @BeforeEach
    void cleanDatabase() {
        jdbc.execute("TRUNCATE organization_members, organizations, users CASCADE");
        loginThrottle.reset(); // the throttle is in-memory state shared by every test of this context: start each test with a clean slate
    }

    // ---- fixtures -------------------------------------------------------------------------------

    protected UUID registerUser(String email) {
        return userService.register(new RegisterRequest("User " + email, email, PASSWORD)).id();
    }

    protected UUID createOrganization(UUID ownerId, String slug) {
        return organizationService.create(ownerId, new CreateOrganizationRequest("Org " + slug, slug, null)).id();
    }

    protected void addMember(UUID organizationId, UUID userId, Role role) {
        memberRepository.saveAndFlush(new OrganizationMember(organizationRepository.getReferenceById(organizationId),
                userRepository.getReferenceById(userId), role));
    }

    // ---- HTTP helpers ---------------------------------------------------------------------------

    protected MockHttpSession login(String email) throws Exception {
        MvcResult result = mvc.perform(post("/api/v1/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(json("email", email, "password", PASSWORD))).andExpect(status().isOk()).andReturn();
        return (MockHttpSession) result.getRequest().getSession(false);
    }

    protected ResultActions getAs(MockHttpSession session, String url) throws Exception {
        return mvc.perform(as(get(url), session));
    }

    protected ResultActions postAs(MockHttpSession session, String url, String body) throws Exception {
        return mvc.perform(as(post(url), session).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    protected ResultActions patchAs(MockHttpSession session, String url, String body) throws Exception {
        return mvc.perform(as(patch(url), session).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    protected ResultActions deleteAs(MockHttpSession session, String url) throws Exception {
        return mvc.perform(as(delete(url), session).with(csrf()));
    }

    private static MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder builder, MockHttpSession session) {
        return session == null ? builder : builder.session(session);
    }

    /** Builds a flat JSON object from alternating keys and string values. */
    protected static String json(String... keysAndValues) {
        StringBuilder out = new StringBuilder("{");
        for (int i = 0; i < keysAndValues.length; i += 2) {
            if (i > 0) {
                out.append(',');
            }
            out.append('"').append(keysAndValues[i]).append("\":\"").append(keysAndValues[i + 1]).append('"');
        }
        return out.append('}').toString();
    }
}
