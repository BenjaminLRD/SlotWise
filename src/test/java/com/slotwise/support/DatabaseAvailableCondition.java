package com.slotwise.support;

import org.junit.jupiter.api.extension.ConditionEvaluationResult;
import org.junit.jupiter.api.extension.ExecutionCondition;
import org.junit.jupiter.api.extension.ExtensionContext;

/**
 * Skips database-backed tests, with an explicit reason in the report, when neither Docker nor an
 * external test database is available. CI always has Docker, so nothing is skipped there.
 */
class DatabaseAvailableCondition implements ExecutionCondition {

    @Override
    public ConditionEvaluationResult evaluateExecutionCondition(ExtensionContext context) {
        if (TestDatabase.isAvailable()) {
            return ConditionEvaluationResult.enabled("PostgreSQL test database available");
        }
        return ConditionEvaluationResult.disabled(
                "Docker is not available and " + TestDatabase.EXTERNAL_URL_VAR + " is not set");
    }
}
