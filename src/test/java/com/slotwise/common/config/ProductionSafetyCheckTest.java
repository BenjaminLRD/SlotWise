package com.slotwise.common.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

class ProductionSafetyCheckTest {

    @Test
    void aStrongPasswordAndSecureCookiesAreAccepted() {
        assertThat(ProductionSafetyCheck.problems("q7Vn2xLk9PzR4mTe8WcY", true)).isEmpty();
    }

    @Test
    void missingBlankAndPlaceholderPasswordsAreRefused() {
        assertThat(ProductionSafetyCheck.problems(null, true)).singleElement().asString().contains("empty");
        assertThat(ProductionSafetyCheck.problems("   ", true)).singleElement().asString().contains("empty");
        assertThat(ProductionSafetyCheck.problems("change-me", true)).singleElement().asString().contains("placeholder");
        assertThat(ProductionSafetyCheck.problems("Change-Me-Please-Now", true)).singleElement().asString().contains("placeholder");
        assertThat(ProductionSafetyCheck.problems("password", true)).singleElement().asString().contains("placeholder");
        assertThat(ProductionSafetyCheck.problems("test-only-not-a-secret", true)).singleElement().asString().contains("placeholder");
    }

    @Test
    void shortPasswordsAreRefused() {
        assertThat(ProductionSafetyCheck.problems("Ab3$xY9", true)).singleElement().asString().contains("shorter than 12");
        assertThat(ProductionSafetyCheck.problems("a".repeat(12), true)).isEmpty();
    }

    @Test
    void insecureSessionCookiesAreRefused() {
        assertThat(ProductionSafetyCheck.problems("q7Vn2xLk9PzR4mTe8WcY", false)).singleElement().asString().contains("cookie.secure");
    }

    @Test
    void startupFailsWithAClearMessageThatNeverContainsTheSecret() {
        MockEnvironment env = new MockEnvironment().withProperty("spring.datasource.password", "hunter2")
                .withProperty("server.servlet.session.cookie.secure", "true");

        assertThatThrownBy(() -> ProductionSafetyCheck.verify(env)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Unsafe production configuration").hasMessageContaining("shorter than 12")
                .hasMessageContaining("docs/deployment.md").hasMessageNotContaining("hunter2");
        ProductionSafetyCheck.verify(new MockEnvironment().withProperty("spring.datasource.password", "q7Vn2xLk9PzR4mTe8WcY")
                .withProperty("server.servlet.session.cookie.secure", "true")); // no exception: a safe configuration
    }

    @Test
    void theThaparDemoSwitchIsRefusedInProductionButFalseOrUnsetIsFine() {
        MockEnvironment safe = new MockEnvironment().withProperty("spring.datasource.password", "q7Vn2xLk9PzR4mTe8WcY")
                .withProperty("server.servlet.session.cookie.secure", "true");
        ProductionSafetyCheck.verify(safe); // unset: fine
        ProductionSafetyCheck.verify(new MockEnvironment().withProperty("spring.datasource.password", "q7Vn2xLk9PzR4mTe8WcY")
                .withProperty("server.servlet.session.cookie.secure", "true").withProperty("slotwise.campus.thapar-demo.enabled", "false"));

        MockEnvironment demo = new MockEnvironment().withProperty("spring.datasource.password", "q7Vn2xLk9PzR4mTe8WcY")
                .withProperty("server.servlet.session.cookie.secure", "true").withProperty("slotwise.campus.thapar-demo.enabled", "true");
        assertThatThrownBy(() -> ProductionSafetyCheck.verify(demo)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("thapar-demo.enabled").hasMessageContaining("Nothing was started")
                .hasMessageNotContaining("q7Vn2xLk9PzR4mTe8WcY");
    }
}
