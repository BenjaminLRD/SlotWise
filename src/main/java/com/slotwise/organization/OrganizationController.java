package com.slotwise.organization;

import java.net.URI;
import java.util.List;
import java.util.UUID;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.slotwise.identity.AccountUserDetails;
import com.slotwise.organization.dto.CreateOrganizationRequest;
import com.slotwise.organization.dto.MembershipSummaryResponse;
import com.slotwise.organization.dto.OrganizationResponse;
import com.slotwise.organization.dto.UpdateOrganizationRequest;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/v1/organizations")
class OrganizationController {

    private final OrganizationService organizations;

    OrganizationController(OrganizationService organizations) {
        this.organizations = organizations;
    }

    @PostMapping
    ResponseEntity<OrganizationResponse> create(@AuthenticationPrincipal AccountUserDetails principal,
            @Valid @RequestBody CreateOrganizationRequest request) {
        OrganizationResponse created = organizations.create(principal.id(), request);
        return ResponseEntity.created(URI.create("/api/v1/organizations/" + created.id())).body(created);
    }

    /** The caller's own memberships. */
    @GetMapping
    List<MembershipSummaryResponse> list(@AuthenticationPrincipal AccountUserDetails principal) {
        return organizations.listMemberships(principal.id());
    }

    @GetMapping("/{organizationId}")
    OrganizationResponse get(@PathVariable UUID organizationId) {
        return organizations.get(organizationId);
    }

    @PatchMapping("/{organizationId}")
    OrganizationResponse update(@PathVariable UUID organizationId,
            @Valid @RequestBody UpdateOrganizationRequest request) {
        return organizations.update(organizationId, request);
    }
}
