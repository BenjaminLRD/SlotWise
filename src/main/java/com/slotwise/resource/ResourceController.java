package com.slotwise.resource;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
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
import com.slotwise.resource.dto.AvailabilityResponse;
import com.slotwise.resource.dto.CalendarResponse;
import com.slotwise.resource.dto.ChangeResourceStatusRequest;
import com.slotwise.resource.dto.CreateResourceRequest;
import com.slotwise.resource.dto.ResourceResponse;
import com.slotwise.resource.dto.UpdateResourceRequest;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Resources", description = "Resource discovery, administration and availability")
class ResourceController {

    private final ResourceService resources;
    private final AvailabilityService availability;

    ResourceController(ResourceService resources, AvailabilityService availability) {
        this.resources = resources;
        this.availability = availability;
    }

    @Operation(summary = "Browse resources in the organizations you belong to",
            description = "Ordinary members never see INACTIVE resources. Filters only narrow the result.")
    @GetMapping("/resources")
    PageResponse<ResourceResponse> list(@RequestParam(required = false) UUID organizationId,
            @RequestParam(required = false) String category, @RequestParam(required = false) String location,
            @RequestParam(required = false) Integer minCapacity, @RequestParam(required = false) ResourceStatus status,
            @RequestParam(defaultValue = "false") boolean manageable, @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return resources.search(new ResourceSearch(organizationId, category, location, minCapacity, status, manageable),
                page, size);
    }

    @Operation(summary = "Resource details")
    @GetMapping("/resources/{resourceId}")
    ResourceResponse get(@PathVariable UUID resourceId) {
        return resources.get(resourceId);
    }

    @Operation(summary = "Operating availability on a local date",
            description = "Weekly hours minus maintenance, in the resource's time zone. Defaults to today in that zone.")
    @GetMapping("/resources/{resourceId}/availability")
    AvailabilityResponse availability(@PathVariable UUID resourceId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return availability.availability(resourceId, date);
    }

    @Operation(summary = "Availability over a date range (calendar)",
            description = "One call for up to 14 local dates (default 7, starting today in the resource's zone): operating "
                    + "hours, available intervals, reserved intervals (bare intervals, no user data) and maintenance, per local day. "
                    + "Days are real local days, so they can be 23 or 25 hours long; every interval has exact instants, wall-clock "
                    + "minutes and elapsed minutes. Maintenance reasons are only included for people who manage the resource. "
                    + "Stale data is harmless: the booking endpoint remains the authority.")
    @GetMapping("/resources/{resourceId}/calendar")
    CalendarResponse calendar(@PathVariable UUID resourceId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) Integer days) {
        return availability.calendar(resourceId, from, days);
    }

    @Operation(summary = "Create a resource (organization administrators)")
    @PostMapping("/organizations/{organizationId}/resources")
    @ResponseStatus(HttpStatus.CREATED)
    ResourceResponse create(@PathVariable UUID organizationId, @Valid @RequestBody CreateResourceRequest request) {
        return resources.create(organizationId, request);
    }

    @Operation(summary = "Categories in use in an organization")
    @GetMapping("/organizations/{organizationId}/resource-categories")
    List<String> categories(@PathVariable UUID organizationId) {
        return resources.categories(organizationId);
    }

    @Operation(summary = "Update resource details (administrators, or the assigned managers)")
    @PatchMapping("/resources/{resourceId}")
    ResourceResponse update(@PathVariable UUID resourceId, @Valid @RequestBody UpdateResourceRequest request) {
        return resources.update(resourceId, request);
    }

    @Operation(summary = "Change status",
            description = "Managers may toggle ACTIVE and UNDER_MAINTENANCE; INACTIVE is administrator-only.")
    @PatchMapping("/resources/{resourceId}/status")
    ResourceResponse changeStatus(@PathVariable UUID resourceId,
            @Valid @RequestBody ChangeResourceStatusRequest request) {
        return resources.changeStatus(resourceId, request.status());
    }
}
