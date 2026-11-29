package com.slotwise.reservation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import com.slotwise.common.exception.BusinessRuleException;
import com.slotwise.common.exception.ConflictException;
import com.slotwise.common.exception.NotFoundException;
import com.slotwise.organization.OrganizationAccess;
import com.slotwise.reservation.dto.BookReservationRequest;
import com.slotwise.reservation.dto.BookingResult;
import com.slotwise.reservation.dto.ReservationResponse;
import com.slotwise.resource.AvailabilityService;
import com.slotwise.resource.Resource;
import com.slotwise.resource.ResourceAccess;
import com.slotwise.resource.ResourceRepository;
import com.slotwise.resource.ResourceStatus;
import com.slotwise.resource.SlotCheck;

/** The booking rules in their order of application, with persistence and neighbouring modules mocked. */
@ExtendWith(MockitoExtension.class)
class BookingTransactionTest {

    @Mock
    private ResourceRepository resources;
    @Mock
    private ReservationRepository reservations;
    @Mock
    private ReservationPolicyRepository policies;
    @Mock
    private AvailabilityService availability;
    @Mock
    private OrganizationAccess organizationAccess;
    @Mock
    private ResourceAccess resourceAccess;
    @Mock
    private ReservationMapper mapper;

    private BookingTransaction booking;
    private Resource resource;
    private final UUID resourceId = UUID.randomUUID();
    private final UUID organizationId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();
    private static final String KEY = "key-0000001";
    private static final Instant NOW = Instant.parse("2026-06-10T08:00:00Z");
    private final BookReservationRequest request = new BookReservationRequest(resourceId, "2026-06-10T10:00", "2026-06-10T11:00");

    @BeforeEach
    void setUp() {
        booking = new BookingTransaction(resources, reservations, policies, availability, organizationAccess,
                resourceAccess, mapper, Clock.fixed(NOW, ZoneOffset.UTC), java.util.List.of());
        resource = new Resource(organizationId, "Lab", null, "Lab", null, 10, "UTC");
        ReflectionTestUtils.setField(resource, "id", resourceId);
        lenient().when(resources.findByIdForUpdate(resourceId)).thenReturn(Optional.of(resource));
        lenient().when(organizationAccess.currentUserId()).thenReturn(Optional.of(userId));
        lenient().when(policies.findById(resourceId)).thenReturn(Optional.empty());
        lenient().when(availability.checkSlot(any(), any(), any())).thenReturn(SlotCheck.AVAILABLE);
        lenient().when(reservations.saveAndFlush(any(Reservation.class))).thenAnswer(call -> call.getArgument(0));
        lenient().when(mapper.map(any(Reservation.class))).thenAnswer(call -> {
            Reservation saved = call.getArgument(0);
            return new ReservationResponse(saved.getId(), saved.getOrganizationId(), saved.getResourceId(), "Lab", "UTC",
                    saved.getUserId(), "User", saved.getStartsAt(), saved.getEndsAt(), null, null, saved.getStatus(),
                    null, null, null, true, null, false, "CONFIRMED");
        });
    }

    @Test
    void theOwnerIsTheAuthenticatedUserAndTheOrganizationIsTheResourcesOwn() {
        BookingResult result = booking.execute(resourceId, request, KEY);

        ArgumentCaptor<Reservation> saved = ArgumentCaptor.forClass(Reservation.class);
        verify(reservations).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getUserId()).isEqualTo(userId);
        assertThat(saved.getValue().getOrganizationId()).isEqualTo(organizationId);
        assertThat(saved.getValue().getStartsAt()).isEqualTo(Instant.parse("2026-06-10T10:00:00Z"));
        assertThat(result.replayed()).isFalse();
    }

    @Test
    void localTimesAreConvertedWithTheResourcesZone() {
        resource.changeTimeZone("Europe/Berlin"); // UTC+2 in June

        booking.execute(resourceId, new BookReservationRequest(resourceId, "2026-06-10T12:00", "2026-06-10T13:00"), KEY);

        ArgumentCaptor<Reservation> saved = ArgumentCaptor.forClass(Reservation.class);
        verify(reservations).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getStartsAt()).isEqualTo(Instant.parse("2026-06-10T10:00:00Z"));
    }

    @Test
    void theEndMustBeAfterTheStart() {
        assertThatThrownBy(() -> booking.execute(resourceId,
                new BookReservationRequest(resourceId, "2026-06-10T11:00", "2026-06-10T10:00"), KEY))
                .isInstanceOf(BusinessRuleException.class);
        verify(reservations, never()).saveAndFlush(any());
    }

    @Test
    void anIntervalOutsideOperatingHoursIsRejected() {
        when(availability.checkSlot(any(), any(), any())).thenReturn(SlotCheck.OUTSIDE_OPERATING_HOURS);

        assertThatThrownBy(() -> booking.execute(resourceId, request, KEY)).isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("operating hours");
        verify(reservations, never()).saveAndFlush(any());
    }

    @Test
    void anIntervalOverlappingMaintenanceIsRejected() {
        when(availability.checkSlot(any(), any(), any())).thenReturn(SlotCheck.OVERLAPS_MAINTENANCE);

        assertThatThrownBy(() -> booking.execute(resourceId, request, KEY)).isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("maintenance");
    }

    @Test
    void anOverlapWithAConfirmedReservationIsAConflict() {
        when(reservations.countOverlapping(any(), any(), any())).thenReturn(1L);

        assertThatThrownBy(() -> booking.execute(resourceId, request, KEY)).isInstanceOf(ConflictException.class);
        verify(reservations, never()).saveAndFlush(any());
    }

    @Test
    void policyViolationsAreRejectedBeforeAnythingIsStored() {
        assertThatThrownBy(() -> booking.execute(resourceId,
                new BookReservationRequest(resourceId, "2026-06-10T10:00", "2026-06-10T10:15"), KEY))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("at least 30");
        verify(reservations, never()).saveAndFlush(any());
    }

    @Test
    void theConfiguredPolicyReplacesTheDefaults() {
        when(policies.findById(resourceId)).thenReturn(Optional.of(new ReservationPolicy(resourceId,
                new ReservationPolicy.Rules(15, 60, 15, 30, 0, 60, 3), null)));

        booking.execute(resourceId, new BookReservationRequest(resourceId, "2026-06-10T10:00", "2026-06-10T10:15"), KEY);

        verify(reservations).saveAndFlush(any(Reservation.class));
    }

    @Test
    void theActiveReservationLimitCountsTheUsersReservationsOfThisResource() {
        when(reservations.countActiveForUser(resourceId, userId, NOW)).thenReturn(3L);

        assertThatThrownBy(() -> booking.execute(resourceId, request, KEY)).isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("maximum of 3");
    }

    @Test
    void inactiveResourcesAreHiddenFromOrdinaryUsersAndRefusedForManagers() {
        resource.changeStatus(ResourceStatus.INACTIVE);

        assertThatThrownBy(() -> booking.execute(resourceId, request, KEY)).isInstanceOf(NotFoundException.class);

        when(resourceAccess.canManage(resourceId)).thenReturn(true);
        assertThatThrownBy(() -> booking.execute(resourceId, request, KEY)).isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("inactive");
    }

    @Test
    void resourcesUnderMaintenanceCannotBeBooked() {
        resource.changeStatus(ResourceStatus.UNDER_MAINTENANCE);

        assertThatThrownBy(() -> booking.execute(resourceId, request, KEY)).isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("maintenance");
    }

    @Test
    void aRetryWithTheSameKeyAndMeaningReturnsTheOriginalWithoutStoringAnything() {
        Instant start = Instant.parse("2026-06-10T10:00:00Z");
        Instant end = Instant.parse("2026-06-10T11:00:00Z");
        Reservation original = new Reservation(organizationId, resourceId, userId, start, end, KEY,
                RequestFingerprint.of(resourceId, start, end));
        when(reservations.findByUserIdAndIdempotencyKey(userId, KEY)).thenReturn(Optional.of(original));

        BookingResult result = booking.execute(resourceId, request, KEY);

        assertThat(result.replayed()).isTrue();
        verify(reservations, never()).saveAndFlush(any());
    }

    @Test
    void theSameKeyWithADifferentRequestIsAConflict() {
        Instant start = Instant.parse("2026-06-10T14:00:00Z");
        Reservation original = new Reservation(organizationId, resourceId, userId, start, start.plusSeconds(3600), KEY,
                RequestFingerprint.of(resourceId, start, start.plusSeconds(3600)));
        when(reservations.findByUserIdAndIdempotencyKey(userId, KEY)).thenReturn(Optional.of(original));

        assertThatThrownBy(() -> booking.execute(resourceId, request, KEY)).isInstanceOf(ConflictException.class)
                .hasMessageContaining("Idempotency-Key");
    }
}
