package com.slotwise.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/**
 * {@code #temporals.format(instant, ...)} uses the JVM default time zone, so combining it with a literal "UTC" label shows
 * the server's local clock as UTC (the defect found in the showcase rehearsal). A template that says UTC must format
 * through {@code @timeDisplay}, which converts explicitly.
 */
class TemplateUtcLabelsTest {

    @Test
    void noTemplateLabelsADefaultZoneFormattedTimeAsUtc() throws Exception {
        List<String> problems = new ArrayList<>();
        for (Resource template : new PathMatchingResourcePatternResolver().getResources("classpath:templates/**/*.html")) {
            String[] lines = new String(template.getInputStream().readAllBytes(), StandardCharsets.UTF_8).split("\n");
            for (int i = 0; i < lines.length; i++) {
                if (lines[i].contains("#temporals.format") && lines[i].contains("UTC")) {
                    problems.add(template.getFilename() + ":" + (i + 1) + " formats in the default zone but says UTC");
                }
            }
        }
        assertThat(problems).isEmpty();
    }

    @Test
    void theInstantPagesUseTheExplicitUtcFormatter() throws Exception {
        for (String page : List.of("notifications", "waitlist", "waitlist-entry", "resource-waitlist", "reservation", "organization")) {
            Resource template = new PathMatchingResourcePatternResolver().getResource("classpath:templates/" + page + ".html");
            String html = new String(template.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            assertThat(html).as(page).contains("@timeDisplay.");
        }
    }
}
