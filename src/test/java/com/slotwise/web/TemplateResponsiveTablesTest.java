package com.slotwise.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/**
 * A data table with four or more columns is wider than a phone. It must sit inside {@code .table-responsive} (which
 * scrolls the table, not the page); the analytics dashboard once overflowed the page by a few pixels at 375 px because
 * three of its tables did not.
 */
class TemplateResponsiveTablesTest {

    private static final Pattern TABLE = Pattern.compile("<table\\b[\\s\\S]*?</table>", Pattern.CASE_INSENSITIVE);
    private static final Pattern HEADER_CELL = Pattern.compile("<th\\b", Pattern.CASE_INSENSITIVE);

    @Test
    void everyTableWithFourOrMoreColumnsScrollsInsideItsOwnWrapper() throws Exception {
        List<String> problems = new ArrayList<>();
        for (Resource template : new PathMatchingResourcePatternResolver().getResources("classpath:templates/**/*.html")) {
            String html = new String(template.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            Matcher matcher = TABLE.matcher(html);
            while (matcher.find()) {
                String table = matcher.group();
                int headerCells = 0;
                Matcher cells = HEADER_CELL.matcher(table);
                while (cells.find()) {
                    headerCells++;
                }
                // each row repeats the header cells only once (thead); count columns of the widest header row
                int columns = headerCells;
                if (columns >= 4) {
                    String before = html.substring(Math.max(0, matcher.start() - 260), matcher.start());
                    if (!before.contains("table-responsive")) {
                        problems.add(template.getFilename() + ": a " + columns + "-column table is not inside .table-responsive");
                    }
                }
            }
        }
        assertThat(problems).isEmpty();
    }
}
