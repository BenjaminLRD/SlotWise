package com.slotwise.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;

import com.slotwise.identity.User;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * PostgreSQL error messages quote the offending values ("Key (email)=(alice@example.com) already exists"). Whatever
 * happens, that text must not reach the application log: logs are kept, shipped and read by people who must not see
 * personal data.
 */
class LogPrivacyIT extends ApiIntegrationTest {

    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private Logger root;

    @BeforeEach
    void capture() {
        root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        appender.start();
        root.addAppender(appender);
    }

    @AfterEach
    void release() {
        root.detachAppender(appender);
        appender.stop();
    }

    @Test
    void aDuplicateKeyErrorDoesNotWriteTheEmailAddressToTheLog() {
        String email = "private.person@example.com";
        userService.register(new com.slotwise.identity.dto.RegisterRequest("Private Person", email, PASSWORD));

        assertThatThrownBy(() -> userRepository.saveAndFlush(new User(email, "Duplicate", "{bcrypt}x")))
                .isInstanceOf(DataIntegrityViolationException.class);

        List<String> offenders = appender.list.stream()
                .filter(event -> (event.getFormattedMessage() + " " + (event.getThrowableProxy() == null ? ""
                        : ch.qos.logback.classic.spi.ThrowableProxyUtil.asString(event.getThrowableProxy()))).contains(email))
                .map(event -> event.getLevel() + " " + event.getLoggerName())
                .toList();
        assertThat(offenders).as("loggers that wrote the email address after a unique-constraint violation").isEmpty();
    }
}
