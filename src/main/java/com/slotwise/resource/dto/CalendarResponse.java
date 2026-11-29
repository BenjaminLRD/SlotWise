package com.slotwise.resource.dto;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.slotwise.resource.ResourceStatus;

/**
 * A resource's availability over a range of local dates, in one response, for a calendar view.
 *
 * <p><b>Time model.</b> Every interval is exact ({@code startsAt}/{@code endsAt} instants). So that a client never has
 * to know time-zone rules, each interval also carries two ready-made positions inside its day:
 * <ul>
 *   <li>{@code startMinute}/{@code endMinute}: the <em>wall-clock</em> minute of the local day (0-1440), for drawing
 *       and labelling ("10:30" is 630);</li>
 *   <li>{@code startOffset}/{@code endOffset}: <em>elapsed</em> minutes since the day began, for arithmetic. On a
 *       daylight-saving day the two differ after the change, and the day's {@code lengthMinutes} is 1380 or 1500.</li>
 * </ul>
 * Only what a calendar needs is returned. Reservations are bare intervals: no user, no id, no detail. Maintenance
 * reasons are included only for people who manage the resource.
 */
public record CalendarResponse(UUID resourceId, String resourceName, ResourceStatus resourceStatus, String timeZone,
        LocalDate from, LocalDate to, Instant serverNow, List<Day> days) {

    /** One local calendar day of the resource. {@code available} is empty unless the resource is ACTIVE. */
    public record Day(LocalDate date, DayOfWeek dayOfWeek, Instant startsAt, Instant endsAt, int lengthMinutes,
            int startWallMinute, String startOffset, String endOffset, DstChange dstChange, boolean closed,
            List<Segment> operating, List<Segment> available, List<Segment> reserved, List<Segment> maintenance) {
    }

    /**
     * A clock change inside the day. {@code type} is GAP (clocks go forward: wall-clock times in
     * {@code [atOffset, atOffset + shiftMinutes)} do not exist) or OVERLAP (clocks go back: the wall-clock times in
     * {@code [atOffset - shiftMinutes, atOffset)} happen twice). {@code atOffset} is the elapsed minute of the change.
     */
    public record DstChange(String type, int atOffset, int shiftMinutes) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Segment(Instant startsAt, Instant endsAt, int startMinute, int endMinute, int startOffset,
            int endOffset, String reason) {
    }
}
