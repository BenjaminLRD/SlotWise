package com.slotwise.resource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;

import com.slotwise.common.exception.BusinessRuleException;
import com.slotwise.common.exception.ConflictException;
import com.slotwise.common.exception.NotFoundException;
import com.slotwise.organization.OrganizationAccess;
import com.slotwise.resource.dto.CreateMaintenanceRequest;
import com.slotwise.resource.dto.MaintenanceResponse;
import com.slotwise.resource.dto.UpdateMaintenanceRequest;

@ExtendWith(MockitoExtension.class)
class MaintenanceServiceTest {

    @Mock
    private MaintenanceRepository maintenance;
    @Mock
    private ResourceLoader loader;
    @Mock
    private OrganizationAccess organizationAccess;

    private MaintenanceService service;
    private final UUID resourceId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        service = new MaintenanceService(maintenance, loader, organizationAccess, java.time.Clock.systemUTC(), java.util.List.of());
        Resource resource = new Resource(UUID.randomUUID(), "Lab", null, "Lab", null, 10, "Europe/Berlin");
        ReflectionTestUtils.setField(resource, "id", resourceId);
        lenient().when(loader.requireForUpdate(resourceId)).thenReturn(resource);
        lenient().when(loader.require(resourceId)).thenReturn(resource);
        lenient().when(organizationAccess.currentUserId()).thenReturn(Optional.of(UUID.randomUUID()));
        lenient().when(maintenance.saveAndFlush(any(MaintenancePeriod.class))).thenAnswer(call -> call.getArgument(0));
    }

    private static CreateMaintenanceRequest request(String start, String end) {
        return new CreateMaintenanceRequest(start, end, "  Repainting  ");
    }

    @Test
    void localTimesAreConvertedUsingTheResourcesZone() {
        MaintenanceResponse response = service.create(resourceId, request("2026-06-10T12:00", "2026-06-10T13:30"));

        assertThat(response.startsAt()).isEqualTo(Instant.parse("2026-06-10T10:00:00Z"));
        assertThat(response.endsAt()).isEqualTo(Instant.parse("2026-06-10T11:30:00Z"));
        assertThat(response.startsAtLocal().toString()).isEqualTo("2026-06-10T12:00");
        assertThat(response.timeZone()).isEqualTo("Europe/Berlin");
        assertThat(response.reason()).isEqualTo("Repainting");
    }

    @Test
    void theEndMustBeAfterTheStart() {
        assertThatThrownBy(() -> service.create(resourceId, request("2026-06-10T13:00", "2026-06-10T12:00")))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("after");
        assertThatThrownBy(() -> service.create(resourceId, request("2026-06-10T13:00", "2026-06-10T13:00")))
                .isInstanceOf(BusinessRuleException.class);
        verify(maintenance, never()).saveAndFlush(any());
    }

    @Test
    void aStartInsideTheDaylightSavingGapIsRejected() {
        assertThatThrownBy(() -> service.create(resourceId, request("2026-03-29T02:30", "2026-03-29T05:00")))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("does not exist");
    }

    @Test
    void overlappingAnExistingPeriodIsAConflict() {
        when(maintenance.countOverlapping(eq(resourceId), any(), any(), any())).thenReturn(1L);

        assertThatThrownBy(() -> service.create(resourceId, request("2026-06-10T12:00", "2026-06-10T13:00")))
                .isInstanceOf(ConflictException.class).hasMessageContaining("overlaps");
        verify(maintenance, never()).saveAndFlush(any());
    }

    @Test
    void theDatabaseConstraintIsTranslatedWhenARaceGetsPastTheCheck() {
        when(maintenance.saveAndFlush(any(MaintenancePeriod.class))).thenThrow(new DataIntegrityViolationException("ex"));

        assertThatThrownBy(() -> service.create(resourceId, request("2026-06-10T12:00", "2026-06-10T13:00")))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void editingChecksOverlapAgainstOtherPeriodsOnly() {
        MaintenancePeriod existing = new MaintenancePeriod(resourceId, Instant.parse("2026-06-10T10:00:00Z"),
                Instant.parse("2026-06-10T11:00:00Z"), "Old", UUID.randomUUID());
        UUID id = UUID.randomUUID();
        ReflectionTestUtils.setField(existing, "id", id);
        when(maintenance.findByIdAndResourceId(id, resourceId)).thenReturn(Optional.of(existing));

        MaintenanceResponse response = service.update(resourceId, id,
                new UpdateMaintenanceRequest("2026-06-10T12:30", null, null)); // 10:30Z in Berlin

        assertThat(response.startsAt()).isEqualTo(Instant.parse("2026-06-10T10:30:00Z"));
        assertThat(response.endsAt()).isEqualTo(Instant.parse("2026-06-10T11:00:00Z"));
        // The period being edited must not count as overlapping itself.
        verify(maintenance).countOverlapping(resourceId, Instant.parse("2026-06-10T10:30:00Z"),
                Instant.parse("2026-06-10T11:00:00Z"), id);
    }

    @Test
    void editingCannotMoveTheStartPastTheEnd() {
        MaintenancePeriod existing = new MaintenancePeriod(resourceId, Instant.parse("2026-06-10T10:00:00Z"),
                Instant.parse("2026-06-10T11:00:00Z"), "Old", UUID.randomUUID());
        UUID id = UUID.randomUUID();
        when(maintenance.findByIdAndResourceId(id, resourceId)).thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> service.update(resourceId, id, new UpdateMaintenanceRequest("2026-06-10T14:00", null, null)))
                .isInstanceOf(BusinessRuleException.class);
    }

    @Test
    void cancelledPeriodsCannotBeEditedOrCancelledAgain() {
        MaintenancePeriod cancelled = new MaintenancePeriod(resourceId, Instant.parse("2026-06-10T10:00:00Z"),
                Instant.parse("2026-06-10T11:00:00Z"), "Old", UUID.randomUUID());
        cancelled.cancel(Instant.now());
        UUID id = UUID.randomUUID();
        when(maintenance.findByIdAndResourceId(id, resourceId)).thenReturn(Optional.of(cancelled));

        assertThatThrownBy(() -> service.update(resourceId, id, new UpdateMaintenanceRequest(null, null, "New")))
                .isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> service.cancel(resourceId, id)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void cancellingMarksThePeriodInsteadOfDeletingIt() {
        MaintenancePeriod period = new MaintenancePeriod(resourceId, Instant.parse("2026-06-10T10:00:00Z"),
                Instant.parse("2026-06-10T11:00:00Z"), "Old", UUID.randomUUID());
        UUID id = UUID.randomUUID();
        when(maintenance.findByIdAndResourceId(id, resourceId)).thenReturn(Optional.of(period));

        service.cancel(resourceId, id);

        assertThat(period.isCancelled()).isTrue();
        verify(maintenance, never()).delete(any(MaintenancePeriod.class));
    }

    @Test
    void aMaintenanceIdFromAnotherResourceIsNotFound() {
        UUID id = UUID.randomUUID();
        when(maintenance.findByIdAndResourceId(id, resourceId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.cancel(resourceId, id)).isInstanceOf(NotFoundException.class);
    }
}
