package com.slotwise.resource;

import java.util.UUID;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.slotwise.resource.dto.WeeklyScheduleRequest;
import com.slotwise.resource.dto.WeeklyScheduleResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/v1/resources/{resourceId}/schedule")
@Tag(name = "Schedules", description = "Recurring weekly operating hours")
class ScheduleController {

    private final ScheduleService schedules;

    ScheduleController(ScheduleService schedules) {
        this.schedules = schedules;
    }

    @Operation(summary = "Weekly schedule (all seven days, local times)")
    @GetMapping
    WeeklyScheduleResponse get(@PathVariable UUID resourceId) {
        return schedules.get(resourceId);
    }

    @Operation(summary = "Replace the whole weekly schedule",
            description = "Days that are not listed become closed. Intervals must not overlap or run overnight.")
    @PutMapping
    WeeklyScheduleResponse replace(@PathVariable UUID resourceId, @Valid @RequestBody WeeklyScheduleRequest request) {
        return schedules.replace(resourceId, request);
    }
}
