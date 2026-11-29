package com.slotwise.showcase;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

import com.slotwise.support.AbstractIntegrationTest;

/** Normal start-up, in every profile and with the Thapar seeder or not, never creates the showcase generator or its runner. */
class ShowcaseWaitlistDisabledByDefaultIT extends AbstractIntegrationTest {

    @Autowired
    ApplicationContext context;

    @Test
    void withoutTheExplicitSwitchNeitherTheGeneratorNorTheRunnerExists() {
        assertThat(context.getBeansOfType(ShowcaseWaitlistGenerator.class)).isEmpty();
        assertThat(context.getBeanNamesForType(ShowcaseWaitlistRunner.class)).isEmpty();
    }
}
