package com.slotwise.reservation.dto;

import java.util.UUID;

import com.slotwise.reservation.ReservationPolicy.Rules;

/** {@code defaults} is true when the resource has not been configured and the application defaults apply. */
public record ReservationPolicyResponse(UUID resourceId, int minDurationMinutes, int maxDurationMinutes,
        int slotMinutes, int maxAdvanceDays, int minNoticeMinutes, int cancellationCutoffMinutes,
        int maxActivePerUser, boolean defaults) {

    public static ReservationPolicyResponse of(UUID resourceId, Rules rules, boolean defaults) {
        return new ReservationPolicyResponse(resourceId, rules.minDurationMinutes(), rules.maxDurationMinutes(),
                rules.slotMinutes(), rules.maxAdvanceDays(), rules.minNoticeMinutes(),
                rules.cancellationCutoffMinutes(), rules.maxActivePerUser(), defaults);
    }
}
