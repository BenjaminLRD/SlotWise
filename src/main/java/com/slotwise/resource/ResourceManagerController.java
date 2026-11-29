package com.slotwise.resource;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.slotwise.organization.dto.MemberResponse;
import com.slotwise.common.web.PageResponse;
import com.slotwise.resource.dto.AssignManagerRequest;
import com.slotwise.common.web.PageResponse;
import com.slotwise.resource.dto.ManagerResponse;
import com.slotwise.common.web.PageResponse;
import com.slotwise.resource.dto.ResourceResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Resource managers", description = "Which RESOURCE_MANAGER members manage which resources")
class ResourceManagerController {

    private final ResourceManagerService managers;

    ResourceManagerController(ResourceManagerService managers) {
        this.managers = managers;
    }

    @Operation(summary = "Managers of a resource (administrators and the resource's managers)")
    @GetMapping("/resources/{resourceId}/managers")
    List<ManagerResponse> list(@PathVariable UUID resourceId) {
        return managers.list(resourceId);
    }

    @Operation(summary = "Members who could still be assigned (administrators), by name, paged",
            description = "page (from 0) and size (default 20, at most 100).")
    @GetMapping("/resources/{resourceId}/managers/eligible")
    PageResponse<MemberResponse> eligible(@PathVariable UUID resourceId, @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return managers.eligibleManagers(resourceId, page, size);
    }

    @Operation(summary = "Assign a RESOURCE_MANAGER member to a resource (administrators only)")
    @PostMapping("/resources/{resourceId}/managers")
    @ResponseStatus(HttpStatus.CREATED)
    ManagerResponse assign(@PathVariable UUID resourceId, @Valid @RequestBody AssignManagerRequest request) {
        return managers.assign(resourceId, request.userId());
    }

    @Operation(summary = "Remove a manager assignment (administrators only)")
    @DeleteMapping("/resources/{resourceId}/managers/{userId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void remove(@PathVariable UUID resourceId, @PathVariable UUID userId) {
        managers.remove(resourceId, userId);
    }

    @Operation(summary = "Resources assigned to one member (administrators only)")
    @GetMapping("/organizations/{organizationId}/managers/{userId}/resources")
    List<ResourceResponse> assignedResources(@PathVariable UUID organizationId, @PathVariable UUID userId) {
        return managers.assignedResources(organizationId, userId);
    }
}
