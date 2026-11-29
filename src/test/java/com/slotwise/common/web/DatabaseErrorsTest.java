package com.slotwise.common.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

class DatabaseErrorsTest {

    private static final String LEAKY = "ERROR: duplicate key value violates unique constraint \"uq_users_email\"\n"
            + "  Detail: Key (email)=(alice@example.com) already exists.";

    private static DataIntegrityViolationException duplicateEmail() {
        SQLException sql = new SQLException(LEAKY, "23505");
        return new DataIntegrityViolationException("could not execute statement [" + LEAKY + "]",
                new ConstraintViolationException(LEAKY, sql, "uq_users_email"));
    }

    @Test
    void describesTheFailureWithoutTheDatabaseMessage() {
        assertThat(DatabaseErrors.describe(duplicateEmail())).isEqualTo("constraint=uq_users_email sqlState=23505");
        assertThat(DatabaseErrors.describe(new SQLException("Detail: Key (x)=(secret)", "40001")))
                .isEqualTo("sqlState=40001 (SQLException)").doesNotContain("secret");
        assertThat(DatabaseErrors.describe(new IllegalStateException("not a database problem"))).isNull();
    }

    @Test
    void neitherWarningsNorErrorsEverContainTheQuotedValues() {
        Logger logger = (Logger) LoggerFactory.getLogger("database-errors-test");
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            DatabaseErrors.warnIntegrity(logger, "Data integrity violation", duplicateEmail());
            DatabaseErrors.error(logger, "Unexpected error", duplicateEmail());
            DatabaseErrors.error(logger, "Unexpected error", new IllegalStateException("plain failure"));

            List<String> text = new ArrayList<>();
            for (ILoggingEvent event : appender.list) {
                text.add(event.getFormattedMessage() + (event.getThrowableProxy() == null ? "" : " " + event.getThrowableProxy().getMessage()));
            }
            assertThat(text).hasSize(3);
            assertThat(text.get(0)).contains("uq_users_email", "23505");
            assertThat(text.get(0) + text.get(1)).doesNotContain("alice@example.com");
            assertThat(appender.list.get(1).getThrowableProxy()).as("no stack trace for database failures").isNull();
            assertThat(appender.list.get(2).getThrowableProxy()).as("other failures keep their stack trace").isNotNull();
        } finally {
            logger.detachAppender(appender);
        }
    }
}
