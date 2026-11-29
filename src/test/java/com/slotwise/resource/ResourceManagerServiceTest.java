package com.slotwise.resource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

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
import com.slotwise.identity.User;
import com.slotwise.organization.MembershipStatus;
import com.slotwise.organization.Organization;
import com.slotwise.organization.OrganizationAccess;
import com.slotwise.organization.OrganizationMember;
import com.slotwise.organization.OrganizationMemberRepository;
import com.slotwise.organization.Role;
import com.slotwise.resource.dto.ManagerResponse;

/** Business rules of manager assignment, with persistence mocked. Authorization is covered by integration tests. */
@ExtendWith(MockitoExtension.class)
class ResourceManagerServiceTest {

    @Mock
    private ManagerAssignmentRepository assignments;
    @Mock
    private OrganizationMemberRepository members;
    @Mock
    private OrganizationAccess organizationAccess;
    @Mock
    private ResourceLoader loader;

    private ResourceManagerService service;
    private final UUID organizationId = UUID.randomUUID();
    private final UUID resourceId = UUID.randomUUID();
    private final UUID adminId = UUID.randomUUID();
    private Organization organization;

    @BeforeEach
    void setUp() {
        service = new ResourceManagerService(assignments, members, organizationAccess, loader);
        organization = new Organization("Org", "org", null);
        ReflectionTestUtils.setField(organization, "id", organizationId);
        Resource resource = new Resource(organizationId, "Lab", null, "Lab", null, 10, "UTC");
        ReflectionTestUtils.setField(resource, "id", resourceId);
        lenient().when(loader.requireForUpdate(resourceId)).thenReturn(resource);
        lenient().when(organizationAccess.currentUserId()).thenReturn(Optional.of(adminId));
        lenient().when(assignments.saveAndFlush(any(ManagerAssignment.class))).thenAnswer(call -> call.getArgument(0));
    }

    private OrganizationMember member(Role role, MembershipStatus status) {
        User user = new User(UUID.randomUUID() + "@example.com", "Member", "hash");
        ReflectionTestUtils.setField(user, "id", UUID.randomUUID());
        OrganizationMember member = new OrganizationMember(organization, user, role);
        member.changeStatus(status);
        lenient().when(members.findInOrganization(organizationId, user.getId())).thenReturn(Optional.of(member));
        return member;
    }

    @Test
    void anActiveResourceManagerCanBeAssigned() {
        OrganizationMember manager = member(Role.RESOURCE_MANAGER, MembershipStatus.ACTIVE);

        ManagerResponse response = service.assign(resourceId, manager.getUser().getId());

        ArgumentCaptor<ManagerAssignment> saved = ArgumentCaptor.forClass(ManagerAssignment.class);
        verify(assignments).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getOrganizationId()).isEqualTo(organizationId);
        assertThat(saved.getValue().getResourceId()).isEqualTo(resourceId);
        assertThat(saved.getValue().getUserId()).isEqualTo(manager.getUser().getId());
        assertThat(response.effective()).isTrue();
    }

    @Test
    void plainUsersCannotBeAssigned() {
        OrganizationMember user = member(Role.USER, MembershipStatus.ACTIVE);

        assertThatThrownBy(() -> service.assign(resourceId, user.getUser().getId()))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("RESOURCE_MANAGER");
        verify(assignments, never()).saveAndFlush(any());
    }

    @Test
    void administratorsAreNotAssignedBecauseTheyAlreadyManageEverything() {
        OrganizationMember admin = member(Role.ADMIN, MembershipStatus.ACTIVE);

        assertThatThrownBy(() -> service.assign(resourceId, admin.getUser().getId()))
                .isInstanceOf(BusinessRuleException.class);
    }

    @Test
    void inactiveMembersCannotBeAssigned() {
        OrganizationMember inactive = member(Role.RESOURCE_MANAGER, MembershipStatus.INACTIVE);

        assertThatThrownBy(() -> service.assign(resourceId, inactive.getUser().getId()))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("inactive");
    }

    @Test
    void usersOutsideTheResourcesOrganizationAreNotFound() {
        // The lookup is scoped by the resource's organization, so a foreign user id simply is not a member.
        when(members.findInOrganization(any(), any())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.assign(resourceId, UUID.randomUUID())).isInstanceOf(NotFoundException.class);
    }

    @Test
    void assigningTwiceIsAConflict() {
        OrganizationMember manager = member(Role.RESOURCE_MANAGER, MembershipStatus.ACTIVE);
        when(assignments.existsByResourceIdAndUserId(resourceId, manager.getUser().getId())).thenReturn(true);

        assertThatThrownBy(() -> service.assign(resourceId, manager.getUser().getId()))
                .isInstanceOf(ConflictException.class);
        verify(assignments, never()).saveAndFlush(any());
    }

    @Test
    void removingAnAssignmentThatDoesNotExistIsNotFound() {
        UUID userId = UUID.randomUUID();
        when(assignments.deleteAssignment(resourceId, userId)).thenReturn(0);

        assertThatThrownBy(() -> service.remove(resourceId, userId)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void removingAnExistingAssignmentSucceeds() {
        UUID userId = UUID.randomUUID();
        when(assignments.deleteAssignment(resourceId, userId)).thenReturn(1);

        service.remove(resourceId, userId);

        verify(assignments).deleteAssignment(resourceId, userId);
    }
}
