package com.slotwise.campus;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Runs {@link ThaparDemoSeeder} once at start-up, <b>only</b> when the property
 * {@code slotwise.campus.thapar-demo.enabled} is {@code true} (environment variable
 * {@code SLOTWISE_CAMPUS_THAPAR_DEMO_ENABLED}). The property is absent or {@code false} everywhere by default, in every
 * profile, so a normal start or deployment never creates any Thapar record: without the property this bean (and the seeder)
 * does not exist. The runner executes after the schema migration, during application start-up, before the application
 * accepts the "started" state. The seeder is additive and idempotent; the {@code prod} profile refuses it altogether.
 */
@Component
@ConditionalOnProperty(prefix = "slotwise.campus.thapar-demo", name = "enabled", havingValue = "true")
class ThaparDemoSeedRunner implements ApplicationRunner {

    private final ThaparDemoSeeder seeder;

    ThaparDemoSeedRunner(ThaparDemoSeeder seeder) {
        this.seeder = seeder;
    }

    @Override
    public void run(ApplicationArguments args) {
        seeder.seed();
    }
}
