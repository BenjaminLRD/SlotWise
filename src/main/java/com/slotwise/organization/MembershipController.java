package com.slotwise.organization;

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
import com.slotwise.organization.dto.AddMemberRequest;
import com.slotwise.organization.dto.ChangeMembershipStatusRequest;
import com.slotwise.organization.dto.ChangeRoleRequest;
import com.slotwise.organization.dto.MemberResponse;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/v1/organizations/{organizationId}/members")
class MembershipController {

    private final MembershipService memberships;

    MembershipController(MembershipService memberships) {
        this.memberships = memberships;
    }

    @io.swagger.v3.oas.annotations.Operation(summary = "List members (administrators), paged",
            description = "Ordered by join date, then id. page (from 0) and size (default 20, at most 100). Returns a page envelope, not an array.")
    @GetMapping
    PageResponse<MemberResponse> list(@PathVariable UUID organizationId, @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return memberships.listMembers(organizationId, page, size);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    MemberResponse add(@PathVariable UUID organizationId, @Valid @RequestBody AddMemberRequest request) {
        return memberships.addMember(organizationId, request);
    }

    @PatchMapping("/{userId}/role")
    MemberResponse changeRole(@PathVariable UUID organizationId, @PathVariable UUID userId,
            @Valid @RequestBody ChangeRoleRequest request) {
        return memberships.changeRole(organizationId, userId, request.role());
    }

    @PatchMapping("/{userId}/status")
    MemberResponse changeStatus(@PathVariable UUID organizationId, @PathVariable UUID userId,
            @Valid @RequestBody ChangeMembershipStatusRequest request) {
        return memberships.changeStatus(organizationId, userId, request.status());
    }

    @DeleteMapping("/{userId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void remove(@PathVariable UUID organizationId, @PathVariable UUID userId) {
        memberships.remove(organizationId, userId);
    }
}
