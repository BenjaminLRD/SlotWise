package com.slotwise.campus;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

import com.slotwise.support.ApiIntegrationTest;

/**
 * A normal application start (no Thapar property) must not even contain the seeder, so no start or deployment can create
 * any Thapar record. This runs in the ordinary full application context used by every other integration test.
 */
class ThaparSeedDisabledByDefaultIT extends ApiIntegrationTest {

    @Autowired
    ApplicationContext context;

    @Test
    void theOrdinaryApplicationContextHasNoThaparSeederAndNoThaparData() {
        assertThat(context.getBeanNamesForType(ThaparDemoSeeder.class)).isEmpty();
        assertThat(context.getBeanNamesForType(ThaparDemoSeedRunner.class)).isEmpty();
        assertThat(context.getEnvironment().getProperty("slotwise.campus.thapar-demo.enabled", Boolean.class, false)).isFalse();
        assertThat(jdbc.queryForObject("select count(*) from organizations where slug = 'tiet-patiala'", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from users where email like '%@thapar.demo.test'", Integer.class)).isZero();
    }
}
