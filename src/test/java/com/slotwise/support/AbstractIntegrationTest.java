package com.slotwise.support;

import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Base class for integration tests: boots the full application against a real PostgreSQL database
 * with all Flyway migrations applied. All subclasses share one Spring context and one database.
 */
@SpringBootTest
@ActiveProfiles("test")
@ExtendWith(DatabaseAvailableCondition.class)
public abstract class AbstractIntegrationTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        TestDatabase.register(registry);
    }
}
