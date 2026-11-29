package com.slotwise.organization;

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
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import com.slotwise.common.exception.BusinessRuleException;
import com.slotwise.common.exception.ConflictException;
import com.slotwise.common.exception.NotFoundException;
import com.slotwise.identity.User;
import com.slotwise.identity.UserRepository;
import com.slotwise.identity.UserStatus;
import com.slotwise.organization.dto.AddMemberRequest;

/** Business rules of membership administration, with the persistence layer mocked. */
@ExtendWith(MockitoExtension.class)
class MembershipServiceTest {

    @Mock
    private OrganizationRepository organizations;
    @Mock
    private OrganizationMemberRepository members;
    @Mock
    private UserRepository users;

    private MembershipService service;
    private Organization organization;
    private final UUID orgId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        service = new MembershipService(organizations, members, users);
        organization = new Organization("Org", "org", null);
        ReflectionTestUtils.setField(organization, "id", orgId);
        lenient().when(organizations.findByIdForUpdate(orgId)).thenReturn(Optional.of(organization));
    }

    private OrganizationMember member(Role role, MembershipStatus status) {
        User user = new User(UUID.randomUUID() + "@example.com", "Member", "hash");
        ReflectionTestUtils.setField(user, "id", UUID.randomUUID());
        OrganizationMember member = new OrganizationMember(organization, user, role);
        member.changeStatus(status);
        lenient().when(members.findInOrganization(orgId, user.getId())).thenReturn(Optional.of(member));
        lenient().when(members.saveAndFlush(member)).thenReturn(member);
        return member;
    }

    private void otherActiveAdmins(OrganizationMember member, long count) {
        lenient().when(members.countOtherActiveAdmins(orgId, member.getUser().getId())).thenReturn(count);
    }

    @Test
    void lastActiveAdministratorCannotBeDemoted() {
        OrganizationMember onlyAdmin = member(Role.ADMIN, MembershipStatus.ACTIVE);
        otherActiveAdmins(onlyAdmin, 0);

        assertThatThrownBy(() -> service.changeRole(orgId, onlyAdmin.getUser().getId(), Role.USER))
                .isInstanceOf(BusinessRuleException.class).hasMessage(MembershipService.LAST_ADMIN_MESSAGE);
        assertThat(onlyAdmin.getRole()).isEqualTo(Role.ADMIN);
    }

    @Test
    void lastActiveAdministratorCannotBeDeactivated() {
        OrganizationMember onlyAdmin = member(Role.ADMIN, MembershipStatus.ACTIVE);
        otherActiveAdmins(onlyAdmin, 0);

        assertThatThrownBy(() -> service.changeStatus(orgId, onlyAdmin.getUser().getId(), MembershipStatus.INACTIVE))
                .isInstanceOf(BusinessRuleException.class);
        assertThat(onlyAdmin.getStatus()).isEqualTo(MembershipStatus.ACTIVE);
    }

    @Test
    void lastActiveAdministratorCannotBeRemoved() {
        OrganizationMember onlyAdmin = member(Role.ADMIN, MembershipStatus.ACTIVE);
        otherActiveAdmins(onlyAdmin, 0);

        assertThatThrownBy(() -> service.remove(orgId, onlyAdmin.getUser().getId()))
                .isInstanceOf(BusinessRuleException.class);
        verify(members, never()).delete(any());
    }

    @Test
    void anAdministratorMayStepDownWhenAnotherActiveAdministratorExists() {
        OrganizationMember admin = member(Role.ADMIN, MembershipStatus.ACTIVE);
        otherActiveAdmins(admin, 1);

        service.changeRole(orgId, admin.getUser().getId(), Role.RESOURCE_MANAGER);

        assertThat(admin.getRole()).isEqualTo(Role.RESOURCE_MANAGER);
    }

    @Test
    void anAdministratorCanBeRemovedWhenAnotherActiveAdministratorExists() {
        OrganizationMember admin = member(Role.ADMIN, MembershipStatus.ACTIVE);
        otherActiveAdmins(admin, 2);

        service.remove(orgId, admin.getUser().getId());

        verify(members).delete(admin);
    }

    @Test
    void keepingAnAdministratorAsAdministratorIsAlwaysAllowed() {
        OrganizationMember onlyAdmin = member(Role.ADMIN, MembershipStatus.ACTIVE);
        otherActiveAdmins(onlyAdmin, 0);

        service.changeRole(orgId, onlyAdmin.getUser().getId(), Role.ADMIN);
        service.changeStatus(orgId, onlyAdmin.getUser().getId(), MembershipStatus.ACTIVE);

        assertThat(onlyAdmin.isActiveAdmin()).isTrue();
    }

    @Test
    void inactiveAdministratorsDoNotCountAsProtected() {
        OrganizationMember inactiveAdmin = member(Role.ADMIN, MembershipStatus.INACTIVE);
        otherActiveAdmins(inactiveAdmin, 0);

        service.remove(orgId, inactiveAdmin.getUser().getId());

        verify(members).delete(inactiveAdmin);
    }

    @Test
    void ordinaryMembersCanBeChangedFreely() {
        OrganizationMember user = member(Role.USER, MembershipStatus.ACTIVE);

        service.changeRole(orgId, user.getUser().getId(), Role.RESOURCE_MANAGER);
        service.changeStatus(orgId, user.getUser().getId(), MembershipStatus.INACTIVE);

        assertThat(user.getRole()).isEqualTo(Role.RESOURCE_MANAGER);
        assertThat(user.getStatus()).isEqualTo(MembershipStatus.INACTIVE);
    }

    @Test
    void memberLookupsAreScopedToTheOrganization() {
        UUID userOfAnotherOrganization = UUID.randomUUID();
        when(members.findInOrganization(orgId, userOfAnotherOrganization)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.changeRole(orgId, userOfAnotherOrganization, Role.USER))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    void addingAnExistingMemberIsAConflict() {
        User user = new User("x@example.com", "X", "hash");
        ReflectionTestUtils.setField(user, "id", UUID.randomUUID());
        when(users.findByEmail("x@example.com")).thenReturn(Optional.of(user));
        when(members.existsByOrganizationIdAndUserId(orgId, user.getId())).thenReturn(true);

        assertThatThrownBy(() -> service.addMember(orgId, new AddMemberRequest(" X@Example.com", Role.USER)))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void disabledAccountsCannotBeAdded() {
        User user = new User("x@example.com", "X", "hash");
        user.changeStatus(UserStatus.DISABLED);
        when(users.findByEmail("x@example.com")).thenReturn(Optional.of(user));

        assertThatThrownBy(() -> service.addMember(orgId, new AddMemberRequest("x@example.com", Role.USER)))
                .isInstanceOf(BusinessRuleException.class);
    }
}
