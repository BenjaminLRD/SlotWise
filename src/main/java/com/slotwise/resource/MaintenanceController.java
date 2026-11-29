package com.slotwise.resource;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.slotwise.common.web.PageResponse;
import com.slotwise.resource.dto.CreateMaintenanceRequest;
import com.slotwise.resource.dto.MaintenanceResponse;
import com.slotwise.resource.dto.UpdateMaintenanceRequest;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/v1/resources/{resourceId}/maintenance")
@Tag(name = "Maintenance", description = "Maintenance and closure periods, half-open [start, end)")
class MaintenanceController {

    private final MaintenanceService maintenance;

    MaintenanceController(MaintenanceService maintenance) {
        this.maintenance = maintenance;
    }

    @Operation(summary = "List maintenance periods (managers), newest first, paged",
            description = "page (from 0) and size (default 20, at most 100). Cancelled periods are listed only with includeCancelled=true.")
    @GetMapping
    PageResponse<MaintenanceResponse> list(@PathVariable UUID resourceId,
            @RequestParam(defaultValue = "false") boolean includeCancelled, @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return maintenance.list(resourceId, includeCancelled, page, size);
    }

    @Operation(summary = "Schedule a maintenance period",
            description = "Times with an offset are exact instants; without one they are local to the resource's zone. 409 on overlap.")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    MaintenanceResponse create(@PathVariable UUID resourceId, @Valid @RequestBody CreateMaintenanceRequest request) {
        return maintenance.create(resourceId, request);
    }

    @Operation(summary = "Edit a maintenance period")
    @PatchMapping("/{maintenanceId}")
    MaintenanceResponse update(@PathVariable UUID resourceId, @PathVariable UUID maintenanceId,
            @Valid @RequestBody UpdateMaintenanceRequest request) {
        return maintenance.update(resourceId, maintenanceId, request);
    }

    @Operation(summary = "Cancel a maintenance period (kept for history)")
    @DeleteMapping("/{maintenanceId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void cancel(@PathVariable UUID resourceId, @PathVariable UUID maintenanceId) {
        maintenance.cancel(resourceId, maintenanceId);
    }
}
