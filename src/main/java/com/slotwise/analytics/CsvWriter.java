package com.slotwise.analytics;

import java.io.IOException;
import java.io.Writer;

/**
 * Minimal RFC 4180 CSV output with spreadsheet-formula protection.
 *
 * <ul>
 *   <li>Fields containing a comma, quote, CR or LF are quoted and embedded quotes doubled; lines end with CRLF.</li>
 *   <li><b>Formula injection</b>: a <em>text</em> field whose first character is {@code =}, {@code +}, {@code -},
 *       {@code @}, tab or carriage return is prefixed with a single quote so that Excel, LibreOffice and Sheets
 *       show it as text instead of evaluating it. Numbers are written with {@link #number} and never altered.</li>
 * </ul>
 */
public final class CsvWriter {

    private final Writer out;

    public CsvWriter(Writer out) {
        this.out = out;
    }

    /** Writes one row of text cells. */
    public void textRow(String... cells) throws IOException {
        row((Object[]) cells);
    }

    /** Writes one row; {@link Number}s are written as is, everything else is treated as protected text. */
    public void row(Object... cells) throws IOException {
        for (int i = 0; i < cells.length; i++) {
            if (i > 0) {
                out.write(',');
            }
            out.write(cell(cells[i]));
        }
        out.write("\r\n");
    }

    public static String cell(Object value) {
        if (value == null) {
            return "";
        }
        if (value instanceof Number number) {
            return number.toString();
        }
        return quote(protect(value.toString()));
    }

    /** Neutralizes a leading formula character. */
    static String protect(String text) {
        if (!text.isEmpty()) {
            char first = text.charAt(0);
            if (first == '=' || first == '+' || first == '-' || first == '@' || first == '\t' || first == '\r') {
                return "'" + text;
            }
        }
        return text;
    }

    static String quote(String text) {
        boolean needsQuotes = text.indexOf(',') >= 0 || text.indexOf('"') >= 0 || text.indexOf('\n') >= 0
                || text.indexOf('\r') >= 0;
        return needsQuotes ? '"' + text.replace("\"", "\"\"") + '"' : text;
    }
}
