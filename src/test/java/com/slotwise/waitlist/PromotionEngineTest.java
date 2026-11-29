package com.slotwise.waitlist;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import com.slotwise.notification.NotificationService;
import com.slotwise.notification.NotificationType;
import com.slotwise.organization.OrganizationMemberRepository;
import com.slotwise.organization.Role;
import com.slotwise.reservation.ReservationHolds;
import com.slotwise.reservation.ReservationPolicy;
import com.slotwise.resource.AvailabilityService;
import com.slotwise.resource.Resource;
import com.slotwise.resource.ResourceRepository;
import com.slotwise.resource.ResourceStatus;
import com.slotwise.resource.SlotCheck;

/**
 * The decisions of the promotion engine in isolation: offer, keep waiting, or close. The real interplay with
 * PostgreSQL (locks, constraints, concurrency) is covered by the integration tests.
 */
@ExtendWith(MockitoExtension.class)
class PromotionEngineTest {

    private static final Instant NOW = Instant.parse("2026-06-10T08:00:00Z");

    @Mock private ResourceRepository resources;
    @Mock private WaitlistRepository entries;
    @Mock private ReservationHolds holds;
    @Mock private AvailabilityService availability;
    @Mock private OrganizationMemberRepository members;
    @Mock private NotificationService notifications;

    private PromotionEngine engine;
    private Resource resource;
    private final UUID resourceId = UUID.randomUUID();
    private final UUID organizationId = UUID.randomUUID();
    private int seq;

    @BeforeEach
    void setUp() {
        engine = newEngine(NOW);
        resource = new Resource(organizationId, "Lab", null, "Lab", null, 10, "UTC");
        ReflectionTestUtils.setField(resource, "id", resourceId);
        lenient().when(resources.findById(resourceId)).thenReturn(Optional.of(resource));
        lenient().when(holds.rulesOf(resourceId)).thenReturn(ReservationPolicy.DEFAULTS);
        lenient().when(members.findActiveRole(any(), any())).thenReturn(Optional.of(Role.USER));
        lenient().when(availability.checkSlot(any(), any(), any())).thenReturn(SlotCheck.AVAILABLE);
        lenient().when(holds.isOccupied(any(), any(), any())).thenReturn(false);
        lenient().when(holds.activeCount(any(), any(), any())).thenReturn(0L);
        lenient().when(holds.place(any(), any(), any(), any(), any(), any(), any())).thenAnswer(call -> UUID.randomUUID());
        lenient().when(entries.findDueOffersForUpdate(any(), any())).thenReturn(List.of());
    }

    private PromotionEngine newEngine(Instant now) {
        return new PromotionEngine(resources, entries, holds, availability, members, notifications,
                new WaitlistProperties(Duration.ofMinutes(10), 5, new WaitlistProperties.Worker(true, Duration.ofSeconds(30))),
                Clock.fixed(now, ZoneOffset.UTC));
    }

    /** An entry for tomorrow 10:00-11:00 (valid under the default policy); createdAt grows with each call. */
    private WaitlistEntry entry(String start, String end) {
        WaitlistEntry entry = new WaitlistEntry(organizationId, resourceId, UUID.randomUUID(), Instant.parse(start),
                Instant.parse(end), NOW.plusSeconds(++seq));
        ReflectionTestUtils.setField(entry, "id", UUID.randomUUID());
        return entry;
    }

    private WaitlistEntry validEntry() {
        return entry("2026-06-11T10:00:00Z", "2026-06-11T11:00:00Z");
    }

    private void queue(WaitlistEntry... queued) {
        when(entries.findQueueForUpdate(resourceId)).thenReturn(List.of(queued));
    }

    // ---- offering -----------------------------------------------------------------------------------

    @Test
    void aFreeValidEntryIsOfferedWithAHoldThatExpiresAfterTheOfferDuration() {
        WaitlistEntry entry = validEntry();
        queue(entry);

        engine.settle(resourceId);

        assertThat(entry.getStatus()).isEqualTo(WaitlistStatus.OFFERED);
        assertThat(entry.getOfferExpiresAt()).isEqualTo(NOW.plus(Duration.ofMinutes(10)));
        assertThat(entry.getReservationId()).isNotNull();
        verify(holds).place(organizationId, resourceId, entry.getUserId(), entry.getStartsAt(), entry.getEndsAt(),
                entry.getId(), NOW.plus(Duration.ofMinutes(10)));
        verify(notifications).notify(eq(entry.getUserId()), eq(NotificationType.WAITLIST_OFFER), any(), any(),
                eq("/waitlist/" + entry.getId()));
    }

    @Test
    void anOfferNeverOutlivesTheStartOfTheTimeItHolds() {
        // 07:55 now, no notice required, the request starts at 08:00 sharp: a ten minute offer is capped at 08:00.
        Instant now = Instant.parse("2026-06-10T07:55:00Z");
        engine = newEngine(now);
        when(holds.rulesOf(resourceId)).thenReturn(new ReservationPolicy.Rules(30, 240, 30, 30, 0, 60, 3));
        WaitlistEntry entry = entry("2026-06-10T08:00:00Z", "2026-06-10T09:00:00Z");
        queue(entry);

        engine.settle(resourceId);

        assertThat(entry.getStatus()).isEqualTo(WaitlistStatus.OFFERED);
        assertThat(entry.getOfferExpiresAt()).isEqualTo(Instant.parse("2026-06-10T08:00:00Z"));
    }

    @Test
    void anEmptyQueueDoesNothingAndAMissingResourceIsIgnored() {
        queue();
        engine.settle(resourceId);
        verify(holds, never()).place(any(), any(), any(), any(), any(), any(), any());

        UUID gone = UUID.randomUUID();
        when(resources.findById(gone)).thenReturn(Optional.empty());
        engine.settle(gone);
        verify(entries, never()).findQueueForUpdate(gone);
    }

    // ---- staying in the queue -------------------------------------------------------------------------

    @Test
    void anEntryWhoseTimeIsStillHeldKeepsWaitingAndIsNotNotified() {
        WaitlistEntry entry = validEntry();
        queue(entry);
        when(holds.isOccupied(resourceId, entry.getStartsAt(), entry.getEndsAt())).thenReturn(true);

        engine.settle(resourceId);

        assertThat(entry.getStatus()).isEqualTo(WaitlistStatus.WAITING);
        verify(holds, never()).place(any(), any(), any(), any(), any(), any(), any());
        verify(notifications, never()).notify(any(), any(), any(), any(), any());
    }

    @Test
    void anEntryAtTheUsersReservationLimitKeepsWaiting() {
        WaitlistEntry entry = validEntry();
        queue(entry);
        when(holds.activeCount(eq(resourceId), eq(entry.getUserId()), any())).thenReturn(3L);

        engine.settle(resourceId);

        assertThat(entry.getStatus()).isEqualTo(WaitlistStatus.WAITING);
        verify(holds, never()).place(any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void aBlockedEarlierEntryDoesNotHoldBackALaterOneWhoseTimeIsFree() {
        WaitlistEntry first = validEntry();
        WaitlistEntry second = entry("2026-06-11T12:00:00Z", "2026-06-11T13:00:00Z");
        queue(first, second);
        when(holds.isOccupied(resourceId, first.getStartsAt(), first.getEndsAt())).thenReturn(true);

        engine.settle(resourceId);

        assertThat(first.getStatus()).isEqualTo(WaitlistStatus.WAITING);
        assertThat(second.getStatus()).isEqualTo(WaitlistStatus.OFFERED);
    }

    @Test
    void entriesAreConsideredInQueueOrderSoAnEarlierOverlappingRequestWins() {
        WaitlistEntry early = validEntry();
        WaitlistEntry late = entry("2026-06-11T10:30:00Z", "2026-06-11T11:30:00Z");
        queue(early, late);
        // Once the first entry has its hold, anything overlapping it is occupied.
        when(holds.place(any(), any(), any(), any(), any(), any(), any())).thenAnswer(call -> {
            when(holds.isOccupied(resourceId, late.getStartsAt(), late.getEndsAt())).thenReturn(true);
            return UUID.randomUUID();
        });

        engine.settle(resourceId);

        assertThat(early.getStatus()).isEqualTo(WaitlistStatus.OFFERED);
        assertThat(late.getStatus()).isEqualTo(WaitlistStatus.WAITING);
    }

    // ---- closing entries that can never be served ---------------------------------------------------------

    @Test
    void anEntryWhoseStartIsTooCloseEndsAsExpiredAndTheQueueMovesOn() {
        WaitlistEntry stale = entry("2026-06-10T08:05:00Z", "2026-06-10T09:05:00Z"); // 5 minutes away, notice is 15
        WaitlistEntry next = validEntry();
        queue(stale, next);

        engine.settle(resourceId);

        assertThat(stale.getStatus()).isEqualTo(WaitlistStatus.EXPIRED);
        assertThat(stale.getCloseReason()).isEqualTo(CloseReason.START_PASSED);
        assertThat(next.getStatus()).isEqualTo(WaitlistStatus.OFFERED);
        verify(notifications).notify(eq(stale.getUserId()), eq(NotificationType.WAITLIST_REQUEST_EXPIRED), any(), any(), any());
    }

    @Test
    void anInactiveOrUnderMaintenanceResourceMakesEntriesIneligible() {
        for (ResourceStatus status : new ResourceStatus[] { ResourceStatus.INACTIVE, ResourceStatus.UNDER_MAINTENANCE }) {
            resource.changeStatus(status);
            WaitlistEntry entry = validEntry();
            queue(entry);

            engine.settle(resourceId);

            assertThat(entry.getStatus()).as(status.name()).isEqualTo(WaitlistStatus.INELIGIBLE);
            assertThat(entry.getCloseReason()).isEqualTo(CloseReason.NO_LONGER_VALID);
            verify(notifications).notify(eq(entry.getUserId()), eq(NotificationType.WAITLIST_INELIGIBLE), any(), any(), any());
        }
    }

    @Test
    void aUserWhoLostAccessIsClosedAsIneligible() {
        WaitlistEntry entry = validEntry();
        queue(entry);
        when(members.findActiveRole(organizationId, entry.getUserId())).thenReturn(Optional.empty());

        engine.settle(resourceId);

        assertThat(entry.getStatus()).isEqualTo(WaitlistStatus.INELIGIBLE);
        assertThat(entry.getCloseDetail()).contains("no longer have access");
    }

    @Test
    void scheduleAndMaintenanceChangesMakeEntriesIneligible() {
        WaitlistEntry outside = validEntry();
        queue(outside);
        when(availability.checkSlot(eq(resourceId), any(), any())).thenReturn(SlotCheck.OUTSIDE_OPERATING_HOURS);
        engine.settle(resourceId);
        assertThat(outside.getStatus()).isEqualTo(WaitlistStatus.INELIGIBLE);
        assertThat(outside.getCloseDetail()).contains("operating hours");

        WaitlistEntry maintenance = validEntry();
        queue(maintenance);
        when(availability.checkSlot(eq(resourceId), any(), any())).thenReturn(SlotCheck.OVERLAPS_MAINTENANCE);
        engine.settle(resourceId);
        assertThat(maintenance.getStatus()).isEqualTo(WaitlistStatus.INELIGIBLE);
        assertThat(maintenance.getCloseDetail()).contains("maintenance");
    }

    @Test
    void aPolicyChangeThatInvalidatesAWaitingRequestMakesItIneligible() {
        WaitlistEntry entry = validEntry(); // 60 minutes
        queue(entry);
        when(holds.rulesOf(resourceId)).thenReturn(new ReservationPolicy.Rules(30, 45, 15, 30, 15, 60, 3)); // max 45 minutes

        engine.settle(resourceId);

        assertThat(entry.getStatus()).isEqualTo(WaitlistStatus.INELIGIBLE);
        assertThat(entry.getCloseDetail()).contains("at most 45 minutes");
    }

    // ---- expiry ---------------------------------------------------------------------------------------------

    @Test
    void anOfferThatRanOutIsReleasedAndItsUserIsToldBeforeTheQueueIsServed() {
        WaitlistEntry expiring = validEntry();
        UUID hold = UUID.randomUUID();
        expiring.offer(hold, NOW.minusSeconds(700), NOW.minusSeconds(100));
        WaitlistEntry next = validEntry();
        when(entries.findDueOffersForUpdate(resourceId, NOW)).thenReturn(List.of(expiring));
        queue(next);

        engine.settle(resourceId);

        verify(holds).release(eq(hold), eq(null), any(), eq(NOW));
        assertThat(expiring.getStatus()).isEqualTo(WaitlistStatus.EXPIRED);
        assertThat(expiring.getCloseReason()).isEqualTo(CloseReason.OFFER_EXPIRED);
        verify(notifications).notify(eq(expiring.getUserId()), eq(NotificationType.WAITLIST_OFFER_EXPIRED), any(), any(), any());
        assertThat(next.getStatus()).isEqualTo(WaitlistStatus.OFFERED);
    }

    @Test
    void closingAnOfferedEntryAlsoReleasesItsHold() {
        WaitlistEntry offered = validEntry();
        UUID hold = UUID.randomUUID();
        offered.offer(hold, NOW, NOW.plusSeconds(600));

        engine.close(resource, offered, new PromotionEngine.Invalid(WaitlistStatus.INELIGIBLE, CloseReason.NO_LONGER_VALID,
                "gone"), NOW);

        verify(holds).release(eq(hold), eq(null), eq("gone"), eq(NOW));
        assertThat(offered.getStatus()).isEqualTo(WaitlistStatus.INELIGIBLE);
    }
}
