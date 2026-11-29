package com.slotwise.campus;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import com.slotwise.support.ApiIntegrationTest;

/**
 * With the explicit switch on, the real start-up runner exists and seeds, and running it again changes nothing. (The test base
 * class empties the tables before every test, so the runner is invoked again here to observe what it creates.)
 */
@TestPropertySource(properties = { "slotwise.campus.thapar-demo.enabled=true", "slotwise.campus.thapar-demo.password=correct-horse-battery" })
class ThaparSeedEnabledIT extends ApiIntegrationTest {

    @Autowired(required = false)
    ThaparDemoSeedRunner runner;
    @Autowired(required = false)
    ThaparDemoSeeder seeder;

    private int count(String sql) {
        return jdbc.queryForObject(sql, Integer.class);
    }

    @Test
    void theSwitchCreatesTheRunnerWhichSeedsOnceAndIsIdempotent() throws Exception {
        assertThat(runner).as("start-up runner").isNotNull();
        assertThat(seeder).as("seeder").isNotNull();
        assertThat(count("select count(*) from organizations where slug = 'tiet-patiala'")).isZero(); // tables were emptied for this test

        runner.run(null);

        assertThat(count("select count(*) from organizations where slug = 'tiet-patiala'")).isEqualTo(1);
        assertThat(count("select count(*) from resources")).isEqualTo(100);
        int users = count("select count(*) from users");
        int members = count("select count(*) from organization_members");
        int schedules = count("select count(*) from resource_schedules");
        int policies = count("select count(*) from reservation_policies");
        int assignments = count("select count(*) from resource_manager_assignments");

        runner.run(null);
        assertThat(seeder.seed().changedAnything()).isFalse();

        assertThat(count("select count(*) from organizations")).isEqualTo(1);
        assertThat(count("select count(*) from resources")).isEqualTo(100);
        assertThat(count("select count(*) from users")).isEqualTo(users);
        assertThat(count("select count(*) from organization_members")).isEqualTo(members);
        assertThat(count("select count(*) from resource_schedules")).isEqualTo(schedules);
        assertThat(count("select count(*) from reservation_policies")).isEqualTo(policies);
        assertThat(count("select count(*) from resource_manager_assignments")).isEqualTo(assignments);
    }
}
