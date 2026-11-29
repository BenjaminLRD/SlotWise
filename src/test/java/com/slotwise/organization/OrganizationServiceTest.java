package com.slotwise.organization;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.slotwise.common.exception.ConflictException;
import com.slotwise.identity.User;
import com.slotwise.identity.UserRepository;
import com.slotwise.organization.dto.CreateOrganizationRequest;
import com.slotwise.organization.dto.OrganizationResponse;

@ExtendWith(MockitoExtension.class)
class OrganizationServiceTest {

    @Mock
    private OrganizationRepository organizations;
    @Mock
    private OrganizationMemberRepository members;
    @Mock
    private UserRepository users;
    @Mock
    private OrganizationAccess access;

    @Test
    void creatorBecomesTheInitialActiveAdministrator() {
        UUID creatorId = UUID.randomUUID();
        User creator = new User("a@example.com", "A", "hash");
        when(organizations.existsBySlug("north-labs")).thenReturn(false);
        when(organizations.saveAndFlush(any(Organization.class))).thenAnswer(call -> call.getArgument(0));
        when(users.getReferenceById(creatorId)).thenReturn(creator);

        OrganizationResponse response = new OrganizationService(organizations, members, users, access)
                .create(creatorId, new CreateOrganizationRequest("  North Labs ", "north-labs", "  "));

        ArgumentCaptor<OrganizationMember> membership = ArgumentCaptor.forClass(OrganizationMember.class);
        verify(members).saveAndFlush(membership.capture());
        assertThat(membership.getValue().getRole()).isEqualTo(Role.ADMIN);
        assertThat(membership.getValue().getStatus()).isEqualTo(MembershipStatus.ACTIVE);
        assertThat(membership.getValue().getUser()).isSameAs(creator);
        assertThat(response.name()).isEqualTo("North Labs");
        assertThat(response.description()).isNull();
        assertThat(response.myRole()).isEqualTo(Role.ADMIN);
    }

    @Test
    void duplicateSlugIsRejectedBeforeAnythingIsWritten() {
        when(organizations.existsBySlug("taken")).thenReturn(true);

        assertThatThrownBy(() -> new OrganizationService(organizations, members, users, access)
                .create(UUID.randomUUID(), new CreateOrganizationRequest("X", "taken", null)))
                .isInstanceOf(ConflictException.class);
        verify(organizations, never()).saveAndFlush(any());
        verify(members, never()).saveAndFlush(any());
    }
}
