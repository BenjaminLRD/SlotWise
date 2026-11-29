package com.slotwise.analytics;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Number formatting rules shared by every report. A ratio whose denominator is zero is {@code null} ("not
 * available"), never 0 and never a division error: 0 % utilization and "no operating time to measure" are different
 * statements.
 */
public final class Ratios {

    private Ratios() {
    }

    /** {@code part / whole * 100}, two decimals; {@code null} when {@code whole} is not positive. */
    public static Double percent(double part, double whole) {
        if (!(whole > 0)) {
            return null;
        }
        return round(part / whole * 100.0, 2);
    }

    /** Seconds as hours, two decimals. */
    public static double hours(double seconds) {
        return round(seconds / 3600.0, 2);
    }

    /** Seconds as minutes, one decimal; {@code null} when {@code count} is zero. */
    public static Double averageMinutes(double totalSeconds, long count) {
        return count <= 0 ? null : round(totalSeconds / count / 60.0, 1);
    }

    /** Average seconds, rounded to whole seconds; {@code null} when {@code count} is zero. */
    public static Long averageSeconds(double totalSeconds, long count) {
        return count <= 0 ? null : Math.round(totalSeconds / count);
    }

    static double round(double value, int places) {
        return BigDecimal.valueOf(value).setScale(places, RoundingMode.HALF_UP).doubleValue();
    }
}
