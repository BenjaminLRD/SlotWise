package com.slotwise.analytics;

/** The reporting periods a dashboard or API call can ask for. See {@link ReportingPeriods} for exact meanings. */
public enum ReportPeriod {
    /** The reference date only. */
    TODAY,
    /** The last 7 calendar days, ending today (today included). */
    LAST_7_DAYS,
    /** The last 30 calendar days, ending today (today included). */
    LAST_30_DAYS,
    /** From the first of the current month through today (month to date). */
    THIS_MONTH,
    /** The whole previous calendar month. */
    PREVIOUS_MONTH,
    /** An explicit {@code from} and {@code to} (both inclusive), at most {@link ReportingPeriods#MAX_DAYS} days. */
    CUSTOM
}
