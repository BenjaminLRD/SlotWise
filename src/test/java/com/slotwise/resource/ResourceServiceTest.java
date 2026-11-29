package com.slotwise.resource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.util.ReflectionTestUtils;

import com.slotwise.common.exception.ConflictException;
import com.slotwise.organization.OrganizationAccess;
import com.slotwise.organization.OrganizationMemberRepository;
import com.slotwise.resource.dto.CreateResourceRequest;
import com.slotwise.resource.dto.ResourceResponse;
import com.slotwise.resource.dto.UpdateResourceRequest;

/** Business rules of resource administration, with persistence and the authorization oracles mocked. */
@ExtendWith(MockitoExtension.class)
class ResourceServiceTest {

    @Mock
    private ResourceRepository resources;
    @Mock
    private OrganizationMemberRepository memberships;
    @Mock
    private ManagerAssignmentRepository assignments;
    @Mock
    private OrganizationAccess organizationAccess;
    @Mock
    private ResourceAccess resourceAccess;
    @Mock
    private ResourceLoader loader;

    private ResourceService service;
    private final UUID organizationId = UUID.randomUUID();
    private final UUID resourceId = UUID.randomUUID();
    private Resource resource;

    @BeforeEach
    void setUp() {
        service = new ResourceService(resources, memberships, assignments, organizationAccess, resourceAccess, loader);
        resource = new Resource(organizationId, "Lab 1", "Old", "Lab", "Room 1", 10, "UTC");
        ReflectionTestUtils.setField(resource, "id", resourceId);
        lenient().when(loader.require(resourceId)).thenReturn(resource);
        lenient().when(resources.saveAndFlush(any(Resource.class))).thenAnswer(call -> call.getArgument(0));
    }

    @Test
    void creatingNormalizesTextAndStartsActive() {
        ResourceResponse created = service.create(organizationId,
                new CreateResourceRequest("  Lab 2 ", "  ", "  Computer   lab ", "", 25, "Europe/Berlin"));

        assertThat(created.name()).isEqualTo("Lab 2");
        assertThat(created.category()).isEqualTo("Computer lab");
        assertThat(created.description()).isNull();
        assertThat(created.location()).isNull();
        assertThat(created.status()).isEqualTo(ResourceStatus.ACTIVE);
        assertThat(created.organizationId()).isEqualTo(organizationId);
    }

    @Test
    void namesAreUniqueWithinTheOrganizationIgnoringCase() {
        when(resources.existsByOrganizationIdAndNameIgnoreCase(organizationId, "LAB 1")).thenReturn(true);

        assertThatThrownBy(() -> service.create(organizationId,
                new CreateResourceRequest("LAB 1", null, "Lab", null, 5, "UTC"))).isInstanceOf(ConflictException.class);
        verify(resources, never()).saveAndFlush(any());
    }

    @Test
    void renamingToAnotherResourcesNameIsAConflict() {
        when(resources.existsByOrganizationIdAndNameIgnoreCaseAndIdNot(organizationId, "Lab 2", resourceId))
                .thenReturn(true);

        assertThatThrownBy(() -> service.update(resourceId,
                new UpdateResourceRequest("Lab 2", null, null, null, null, null))).isInstanceOf(ConflictException.class);
    }

    @Test
    void partialUpdatesLeaveOtherFieldsAndTheOrganizationUntouched() {
        ResourceResponse updated = service.update(resourceId,
                new UpdateResourceRequest(null, "", null, null, 40, null));

        assertThat(updated.capacity()).isEqualTo(40);
        assertThat(updated.description()).isNull(); // empty string clears
        assertThat(updated.name()).isEqualTo("Lab 1");
        assertThat(updated.location()).isEqualTo("Room 1");
        assertThat(updated.organizationId()).isEqualTo(organizationId);
    }

    @Test
    void managersCanSwitchBetweenActiveAndUnderMaintenance() {
        // Not touching INACTIVE, so no administrator check is needed at all.
        ResourceResponse result = service.changeStatus(resourceId, ResourceStatus.UNDER_MAINTENANCE);

        assertThat(result.status()).isEqualTo(ResourceStatus.UNDER_MAINTENANCE);
    }

    @Test
    void managersCannotDeactivateAResource() {
        when(resourceAccess.isAdminOfOwner(resourceId)).thenReturn(false);

        assertThatThrownBy(() -> service.changeStatus(resourceId, ResourceStatus.INACTIVE))
                .isInstanceOf(AccessDeniedException.class);
        assertThat(resource.getStatus()).isEqualTo(ResourceStatus.ACTIVE);
    }

    @Test
    void managersCannotReactivateAnInactiveResource() {
        resource.changeStatus(ResourceStatus.INACTIVE);
        when(resourceAccess.isAdminOfOwner(resourceId)).thenReturn(false);

        assertThatThrownBy(() -> service.changeStatus(resourceId, ResourceStatus.ACTIVE))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void administratorsCanDeactivateAndReactivate() {
        when(resourceAccess.isAdminOfOwner(resourceId)).thenReturn(true);

        assertThat(service.changeStatus(resourceId, ResourceStatus.INACTIVE).status()).isEqualTo(ResourceStatus.INACTIVE);
        assertThat(service.changeStatus(resourceId, ResourceStatus.ACTIVE).status()).isEqualTo(ResourceStatus.ACTIVE);
    }
}
