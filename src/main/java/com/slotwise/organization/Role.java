package com.slotwise.organization;

/** Organization-specific role, ordered from least to most privileged. */
public enum Role {
    USER,
    RESOURCE_MANAGER,
    ADMIN;

    public boolean isAtLeast(Role required) {
        return compareTo(required) >= 0;
    }
}
