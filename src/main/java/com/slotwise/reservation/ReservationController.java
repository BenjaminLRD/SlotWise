package com.slotwise.reservation;

import java.time.Instant;
import java.util.UUID;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.slotwise.common.web.PageResponse;
import com.slotwise.reservation.dto.BookReservationRequest;
import com.slotwise.reservation.dto.BookingResult;
import com.slotwise.reservation.dto.CancelReservationRequest;
import com.slotwise.reservation.dto.ReservationResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Reservations", description = "Booking, cancellation and history")
class ReservationController {

    private final ReservationService reservations;

    ReservationController(ReservationService reservations) {
        this.reservations = reservations;
    }

    @Operation(summary = "Book a resource",
            description = "The owner is the authenticated user. Requires an Idempotency-Key header: a retry with the same "
                    + "key and request returns the original reservation (200, Idempotency-Replayed: true); the same key "
                    + "with a different request is 409. 409 also when the time is already reserved.")
    @PostMapping("/reservations")
    ResponseEntity<ReservationResponse> book(@RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody BookReservationRequest request) {
        BookingResult result = reservations.book(request, idempotencyKey);
        if (result.replayed()) {
            return ResponseEntity.ok().header("Idempotency-Replayed", "true").body(result.reservation());
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(result.reservation());
    }

    @Operation(summary = "Cancel a reservation",
            description = "The booker (until the policy's cancellation cutoff) or an organization administrator. Idempotent.")
    @PostMapping("/reservations/{reservationId}/cancel")
    ReservationResponse cancel(@PathVariable UUID reservationId,
            @Valid @RequestBody(required = false) CancelReservationRequest request) {
        return reservations.cancel(reservationId, request == null ? null : request.reason());
    }

    @Operation(summary = "A reservation (booker, organization administrator, or the resource's managers)")
    @GetMapping("/reservations/{reservationId}")
    ReservationResponse get(@PathVariable UUID reservationId) {
        return reservations.get(reservationId);
    }

    @Operation(summary = "My reservations",
            description = "Filters: view=UPCOMING|PAST|CANCELLED|ALL, resourceId, from, to (ISO instants, on the start time).")
    @GetMapping("/reservations/me")
    PageResponse<ReservationResponse> mine(@RequestParam(required = false) ReservationView view,
            @RequestParam(required = false) UUID resourceId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return reservations.listMine(new ReservationQuery(view, resourceId, from, to), page, size);
    }

    @Operation(summary = "Reservations of a resource (administrators and the resource's managers)")
    @GetMapping("/resources/{resourceId}/reservations")
    PageResponse<ReservationResponse> forResource(@PathVariable UUID resourceId,
            @RequestParam(required = false) ReservationView view,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return reservations.listForResource(resourceId, new ReservationQuery(view, null, from, to), page, size);
    }
}
