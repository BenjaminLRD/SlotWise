package com.slotwise.waitlist;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.slotwise.common.web.PageResponse;
import com.slotwise.reservation.dto.ReservationResponse;
import com.slotwise.waitlist.dto.AcceptResult;
import com.slotwise.waitlist.dto.JoinResult;
import com.slotwise.waitlist.dto.JoinWaitlistRequest;
import com.slotwise.waitlist.dto.WaitlistEntryResponse;
import com.slotwise.waitlist.dto.WaitlistQueueItem;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Waitlist", description = "Waiting for an occupied time, offers and their acceptance")
class WaitlistController {

    private final WaitlistService waitlist;

    WaitlistController(WaitlistService waitlist) {
        this.waitlist = waitlist;
    }

    @Operation(summary = "Join a resource's waitlist for an occupied time",
            description = "The user is the authenticated caller. 201 for a new entry; 200 (replayed) when the caller is already "
                    + "waiting for exactly this interval. 409 when the time is actually free (book it instead). The same "
                    + "duration, notice, advance and schedule rules as a booking apply (422).")
    @PostMapping("/resources/{resourceId}/waitlist")
    ResponseEntity<WaitlistEntryResponse> join(@PathVariable UUID resourceId, @Valid @RequestBody JoinWaitlistRequest request) {
        JoinResult result = waitlist.join(resourceId, request);
        return result.replayed() ? ResponseEntity.ok().header("Idempotency-Replayed", "true").body(result.entry())
                : ResponseEntity.status(HttpStatus.CREATED).body(result.entry());
    }

    @Operation(summary = "The queue of a resource (administrators and the resource's managers)",
            description = "Anonymous: times, order and state, no user data. view=ACTIVE (default)|HISTORY|ALL.")
    @GetMapping("/resources/{resourceId}/waitlist")
    PageResponse<WaitlistQueueItem> forResource(@PathVariable UUID resourceId,
            @RequestParam(required = false) WaitlistView view, @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return waitlist.listForResource(resourceId, view, page, size);
    }

    @Operation(summary = "My waitlist entries", description = "view=ACTIVE|HISTORY|ALL (default ALL).")
    @GetMapping("/waitlist/me")
    PageResponse<WaitlistEntryResponse> mine(@RequestParam(required = false) WaitlistView view,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return waitlist.listMine(view, page, size);
    }

    @Operation(summary = "One of my waitlist entries (owner only)")
    @GetMapping("/waitlist/{id}")
    WaitlistEntryResponse get(@PathVariable UUID id) {
        return waitlist.get(id);
    }

    @Operation(summary = "Accept my offer",
            description = "Atomically turns the held time into a confirmed reservation and returns it. Repeating the request "
                    + "returns the same reservation. 410 if the offer expired; 409 if there is no pending offer.")
    @PostMapping("/waitlist/{id}/accept")
    ResponseEntity<ReservationResponse> accept(@PathVariable UUID id) {
        AcceptResult result = waitlist.accept(id);
        return result.replayed() ? ResponseEntity.ok().header("Idempotency-Replayed", "true").body(result.reservation())
                : ResponseEntity.ok(result.reservation());
    }

    @Operation(summary = "Decline my offer",
            description = "Releases the held time to the next eligible waiter. Idempotent; the entry ends as CANCELLED (DECLINED).")
    @PostMapping("/waitlist/{id}/decline")
    WaitlistEntryResponse decline(@PathVariable UUID id) {
        return waitlist.decline(id);
    }

    @Operation(summary = "Cancel my waiting request or pending offer", description = "Idempotent.")
    @PostMapping("/waitlist/{id}/cancel")
    WaitlistEntryResponse cancel(@PathVariable UUID id) {
        return waitlist.cancel(id);
    }
}
