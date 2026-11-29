package com.slotwise.organization;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class RoleTest {

    @Test
    void rolesAreOrderedByPrivilege() {
        assertThat(Role.ADMIN.isAtLeast(Role.RESOURCE_MANAGER)).isTrue();
        assertThat(Role.ADMIN.isAtLeast(Role.ADMIN)).isTrue();
        assertThat(Role.RESOURCE_MANAGER.isAtLeast(Role.USER)).isTrue();
        assertThat(Role.RESOURCE_MANAGER.isAtLeast(Role.ADMIN)).isFalse();
        assertThat(Role.USER.isAtLeast(Role.RESOURCE_MANAGER)).isFalse();
    }

    @Test
    void onlyTheThreeDocumentedRolesExist() {
        assertThat(Role.values()).containsExactly(Role.USER, Role.RESOURCE_MANAGER, Role.ADMIN);
    }

    @Test
    void unknownRoleNamesAreRejected() {
        assertThatThrownBy(() -> Role.valueOf("SUPERUSER")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Role.valueOf("admin")).isInstanceOf(IllegalArgumentException.class);
    }
}
