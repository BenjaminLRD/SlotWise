package com.slotwise.support;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

@AutoConfigureMockMvc
class HealthEndpointIT extends AbstractIntegrationTest {

    @Autowired
    private MockMvc mvc;

    @Test
    void healthIsPublicAndReportsUpWhenDatabaseIsReachable() throws Exception {
        mvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components").doesNotExist());
    }

    @Test
    void livenessAndReadinessProbesArePublicAndLeakNothing() throws Exception {
        mvc.perform(get("/actuator/health/liveness")).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP")).andExpect(jsonPath("$.components").doesNotExist());
        mvc.perform(get("/actuator/health/readiness")).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP")).andExpect(jsonPath("$.components").doesNotExist());
    }

    @Test
    void readinessIncludesTheDatabaseButLivenessDoesNot(@Autowired org.springframework.core.env.Environment environment) {
        org.assertj.core.api.Assertions.assertThat(environment.getProperty("management.endpoint.health.group.readiness.include"))
                .isEqualTo("readinessState,db");
        org.assertj.core.api.Assertions.assertThat(environment.getProperty("management.endpoint.health.group.liveness.include"))
                .as("liveness keeps Spring's default (process state only)").isNull();
    }

    @Test
    void landingPageRendersWithFullApplicationContext() throws Exception {
        mvc.perform(get("/")).andExpect(status().isOk());
    }

    @Test
    void otherActuatorEndpointsAreNotPublic() throws Exception {
        // Anonymous callers are sent to the login page rather than shown the endpoint.
        mvc.perform(get("/actuator/env")).andExpect(status().is3xxRedirection());
    }
}
