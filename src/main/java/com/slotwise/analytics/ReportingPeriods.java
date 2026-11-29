package com.slotwise.analytics;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;

import com.slotwise.common.exception.BadRequestException;

/**
 * Turns a requested period into an inclusive range of calendar dates. Pure: the clock and zone are parameters,
 * there is no JVM-default zone anywhere.
 *
 * <p><b>Convention.</b> A period is a range of <em>calendar dates</em>. Each resource interprets those dates in its
 * own IANA time zone (the organization has no zone of its own): the window for a resource is
 * {@code [from 00:00, to+1 00:00)} in that resource's zone, converted to exact instants by PostgreSQL. So "the
 * 10th" means the 10th on the wall clock of each resource, and a resource in Tokyo and one in New York each
 * contribute their own local 10th. Only the <em>relative</em> periods (today, last 7 days, ...) need a reference
 * date: it is "today" in the reference zone (UTC by default for organization reports, the resource's own zone for
 * resource reports).
 */
public final class ReportingPeriods {

    /** The longest custom range, which also bounds every export and every aggregation. */
    public static final int MAX_DAYS = 366;
    static final LocalDate EARLIEST = LocalDate.of(2000, 1, 1);
    static final LocalDate LATEST = LocalDate.of(2100, 12, 31);

    private ReportingPeriods() {
    }

    /** An inclusive range of calendar dates. */
    public record DateRange(LocalDate from, LocalDate to) {

        public int days() {
            return (int) (ChronoUnit.DAYS.between(from, to) + 1);
        }
    }

    /**
     * @param period the requested period; {@code null} means "custom" when dates are given, else the last 30 days
     * @param from   custom start (inclusive); only with {@code CUSTOM} (or no period)
     * @param to     custom end (inclusive)
     * @param today  today's date in the reference zone
     */
    public static DateRange resolve(ReportPeriod period, LocalDate from, LocalDate to, LocalDate today) {
        boolean datesGiven = from != null || to != null;
        ReportPeriod effective = period != null ? period : datesGiven ? ReportPeriod.CUSTOM : ReportPeriod.LAST_30_DAYS;
        if (effective != ReportPeriod.CUSTOM) {
            if (datesGiven) {
                throw new BadRequestException("from and to can only be used with period=CUSTOM.");
            }
            return switch (effective) {
                case TODAY -> new DateRange(today, today);
                case LAST_7_DAYS -> new DateRange(today.minusDays(6), today);
                case LAST_30_DAYS -> new DateRange(today.minusDays(29), today);
                case THIS_MONTH -> new DateRange(today.withDayOfMonth(1), today);
                case PREVIOUS_MONTH -> {
                    LocalDate first = today.withDayOfMonth(1).minusMonths(1);
                    yield new DateRange(first, first.withDayOfMonth(first.lengthOfMonth()));
                }
                case CUSTOM -> throw new IllegalStateException();
            };
        }
        if (from == null || to == null) {
            throw new BadRequestException("A custom period needs both from and to (ISO dates, e.g. 2026-06-01).");
        }
        if (to.isBefore(from)) {
            throw new BadRequestException("The end of the range must not be before its start.");
        }
        if (from.isBefore(EARLIEST) || to.isAfter(LATEST)) {
            throw new BadRequestException("Dates must be between " + EARLIEST + " and " + LATEST + ".");
        }
        DateRange range = new DateRange(from, to);
        if (range.days() > MAX_DAYS) {
            throw new BadRequestException("A report can cover at most " + MAX_DAYS + " days; this range covers "
                    + range.days() + ".");
        }
        return range;
    }

    /** Parses a reference zone; only IANA region ids (e.g. {@code Europe/Berlin}, {@code UTC}) are accepted. */
    public static ZoneId zone(String id) {
        if (id == null || id.isBlank()) {
            return ZoneId.of("UTC");
        }
        if (!ZoneId.getAvailableZoneIds().contains(id.strip())) {
            throw new BadRequestException("'" + id + "' is not a known IANA time zone (for example Europe/Berlin).");
        }
        return ZoneId.of(id.strip());
    }

    public static LocalDate today(Clock clock, ZoneId zone) {
        return LocalDate.now(clock.withZone(zone));
    }
}
