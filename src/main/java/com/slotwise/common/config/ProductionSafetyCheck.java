package com.slotwise.common.config;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.context.EnvironmentAware;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * Refuses to start the {@code prod} profile with unsafe configuration, with a message that says what to fix and never
 * prints a secret. Spring already fails when {@code SLOTWISE_DB_PASSWORD} is missing; this adds the cases it cannot know
 * about: a blank, tiny or well-known placeholder password (such as the one in {@code .env.example}), and session cookies
 * that would be sent over plain HTTP.
 *
 * <p>It is a {@link BeanFactoryPostProcessor} on purpose: it runs before any bean (the data source, Flyway) is created,
 * so the clear message appears instead of a database authentication error.
 */
@Component
@Profile("prod")
class ProductionSafetyCheck implements BeanFactoryPostProcessor, EnvironmentAware {

    static final int MIN_PASSWORD_LENGTH = 12;

    private static final Set<String> KNOWN_PLACEHOLDERS = Set.of("change-me", "changeme", "password", "postgres", "slotwise",
            "secret", "admin", "test-only-not-a-secret", "replace-me", "replace-with-a-generated-password");

    private Environment environment;

    @Override
    public void setEnvironment(Environment environment) {
        this.environment = environment;
    }

    @Override
    public void postProcessBeanFactory(ConfigurableListableBeanFactory beanFactory) {
        verify(environment);
    }

    /** Throws {@link IllegalStateException} (naming what to fix, never the secret) when the configuration is unsafe. */
    static void verify(Environment environment) {
        List<String> problems = problems(environment.getProperty("spring.datasource.password"),
                environment.getProperty("server.servlet.session.cookie.secure", Boolean.class, false));
        if (environment.getProperty("slotwise.campus.thapar-demo.enabled", Boolean.class, false)) {
            problems.add("slotwise.campus.thapar-demo.enabled (SLOTWISE_CAMPUS_THAPAR_DEMO_ENABLED) must not be true in production: "
                    + "it creates demonstration accounts and data.");
        }
        if (!problems.isEmpty()) {
            throw new IllegalStateException("Unsafe production configuration:\n - " + String.join("\n - ", problems)
                    + "\nSee docs/deployment.md (\"Environment variables\"). Nothing was started.");
        }
    }

    /** The configuration problems, as messages that contain no secret values. */
    static List<String> problems(String databasePassword, boolean secureCookies) {
        List<String> problems = new ArrayList<>();
        if (databasePassword == null || databasePassword.isBlank()) {
            problems.add("SLOTWISE_DB_PASSWORD is empty: set a strong, generated database password.");
        } else {
            String normalized = databasePassword.strip().toLowerCase(Locale.ROOT);
            if (KNOWN_PLACEHOLDERS.contains(normalized) || normalized.startsWith("change-me") || normalized.startsWith("changeme")) {
                problems.add("SLOTWISE_DB_PASSWORD is a well-known placeholder: generate a real one (scripts/init-env.ps1 or scripts/init-env.sh).");
            } else if (databasePassword.length() < MIN_PASSWORD_LENGTH) {
                problems.add("SLOTWISE_DB_PASSWORD is shorter than " + MIN_PASSWORD_LENGTH + " characters.");
            }
        }
        if (!secureCookies) {
            problems.add("server.servlet.session.cookie.secure must be true in production (session cookies only over HTTPS).");
        }
        return problems;
    }
}
