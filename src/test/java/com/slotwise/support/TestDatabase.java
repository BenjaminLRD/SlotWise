package com.slotwise.support;

import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Supplies the PostgreSQL instance used by integration tests.
 *
 * <ul>
 *   <li>Default: a throw-away {@code postgres:17-alpine} Testcontainers container shared by the whole
 *       test JVM (cleaned up automatically on exit).</li>
 *   <li>Fallback for machines without Docker: set {@code SLOTWISE_TEST_DB_URL},
 *       {@code SLOTWISE_TEST_DB_USER} and {@code SLOTWISE_TEST_DB_PASSWORD} to use an existing,
 *       disposable PostgreSQL database. Never point these at a database holding real data.</li>
 * </ul>
 */
final class TestDatabase {

    static final String EXTERNAL_URL_VAR = "SLOTWISE_TEST_DB_URL";
    private static final String EXTERNAL_USER_VAR = "SLOTWISE_TEST_DB_USER";
    private static final String EXTERNAL_PASSWORD_VAR = "SLOTWISE_TEST_DB_PASSWORD";

    private static PostgreSQLContainer container;

    private TestDatabase() {
    }

    static boolean isExternal() {
        String url = System.getenv(EXTERNAL_URL_VAR);
        return url != null && !url.isBlank();
    }

    static boolean isAvailable() {
        return isExternal() || DockerClientFactory.instance().isDockerAvailable();
    }

    static void register(DynamicPropertyRegistry registry) {
        if (isExternal()) {
            registry.add("spring.datasource.url", () -> System.getenv(EXTERNAL_URL_VAR));
            registry.add("spring.datasource.username", () -> System.getenv(EXTERNAL_USER_VAR));
            registry.add("spring.datasource.password", () -> System.getenv(EXTERNAL_PASSWORD_VAR));
        } else {
            registry.add("spring.datasource.url", () -> container().getJdbcUrl());
            registry.add("spring.datasource.username", () -> container().getUsername());
            registry.add("spring.datasource.password", () -> container().getPassword());
        }
    }

    private static synchronized PostgreSQLContainer container() {
        if (container == null) {
            container = new PostgreSQLContainer("postgres:17-alpine");
            container.start();
        }
        return container;
    }
}
