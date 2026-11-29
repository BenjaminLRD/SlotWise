package com.slotwise.support;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;

/** Guards the security- and persistence-relevant defaults against accidental regression. */
class ApplicationConfigurationIT extends AbstractIntegrationTest {

    @Autowired
    private Environment env;

    @Test
    void sessionCookieIsHttpOnlyAndSameSiteLax() {
        assertThat(env.getProperty("server.servlet.session.cookie.http-only", Boolean.class)).isTrue();
        assertThat(env.getProperty("server.servlet.session.cookie.same-site")).isEqualToIgnoringCase("lax");
    }

    @Test
    void hibernateOnlyValidatesTheFlywayManagedSchema() {
        assertThat(env.getProperty("spring.jpa.hibernate.ddl-auto")).isEqualTo("validate");
        assertThat(env.getProperty("spring.jpa.open-in-view", Boolean.class)).isFalse();
    }
}
