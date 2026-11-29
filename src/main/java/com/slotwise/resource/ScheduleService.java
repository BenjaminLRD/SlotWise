package com.slotwise.resource;

import java.time.DayOfWeek;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.slotwise.resource.dto.DaySchedule;
import com.slotwise.resource.dto.OperatingInterval;
import com.slotwise.resource.dto.WeeklyScheduleRequest;
import com.slotwise.resource.dto.WeeklyScheduleResponse;

/**
 * Weekly operating hours. The schedule is always replaced as a whole inside one transaction while holding the
 * resource's row lock, so concurrent editors cannot interleave and the exclusion constraint in the database
 * never sees a half-written schedule.
 */
@Service
public class ScheduleService {

    private final ScheduleRepository schedules;
    private final ResourceLoader loader;

    ScheduleService(ScheduleRepository schedules, ResourceLoader loader) {
        this.schedules = schedules;
        this.loader = loader;
    }

    @PreAuthorize("@resourceAccess.isMemberOfOwner(#resourceId)")
    @Transactional(readOnly = true)
    public WeeklyScheduleResponse get(UUID resourceId) {
        Resource resource = loader.requireVisible(resourceId);
        return toResponse(resource, schedules.findAllForResource(resourceId));
    }

    @PreAuthorize("@resourceAccess.canManage(#resourceId)")
    @Transactional
    public WeeklyScheduleResponse replace(UUID resourceId, WeeklyScheduleRequest request) {
        Map<DayOfWeek, List<OperatingInterval>> open = ScheduleValidator.validate(request.days());
        Resource resource = loader.requireForUpdate(resourceId);

        schedules.deleteAllForResource(resourceId);
        List<ScheduleEntry> entries = new ArrayList<>();
        open.forEach((day, intervals) -> intervals.forEach(
                interval -> entries.add(new ScheduleEntry(resourceId, day, interval.opensAt(), interval.closesAt()))));
        schedules.saveAllAndFlush(entries);
        return toResponse(resource, entries);
    }

    static WeeklyScheduleResponse toResponse(Resource resource, List<ScheduleEntry> entries) {
        List<DaySchedule> days = new ArrayList<>();
        for (DayOfWeek day : DayOfWeek.values()) {
            List<OperatingInterval> intervals = entries.stream().filter(entry -> entry.day() == day)
                    .sorted(java.util.Comparator.comparing(ScheduleEntry::getOpensAt))
                    .map(entry -> new OperatingInterval(entry.getOpensAt(), entry.getClosesAt())).toList();
            days.add(new DaySchedule(day, intervals.isEmpty(), intervals));
        }
        return new WeeklyScheduleResponse(resource.getId(), resource.getTimeZone(), days);
    }
}
