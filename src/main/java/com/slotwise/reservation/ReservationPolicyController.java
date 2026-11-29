package com.slotwise.reservation;

import java.util.UUID;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.slotwise.reservation.dto.ReservationPolicyRequest;
import com.slotwise.reservation.dto.ReservationPolicyResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/v1/resources/{resourceId}/reservation-policy")
@Tag(name = "Reservation policies", description = "Per-resource booking rules")
class ReservationPolicyController {

    private final ReservationPolicyService policies;

    ReservationPolicyController(ReservationPolicyService policies) {
        this.policies = policies;
    }

    @Operation(summary = "The booking policy (any member; defaults apply until configured)")
    @GetMapping
    ReservationPolicyResponse get(@PathVariable UUID resourceId) {
        return policies.get(resourceId);
    }

    @Operation(summary = "Replace the booking policy (organization administrators only)")
    @PutMapping
    ReservationPolicyResponse update(@PathVariable UUID resourceId, @Valid @RequestBody ReservationPolicyRequest request) {
        return policies.update(resourceId, request);
    }
}
