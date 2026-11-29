package com.slotwise.resource;

/** Lifecycle of a resource. INACTIVE is the soft-delete state: hidden from ordinary users, history kept. */
public enum ResourceStatus {
    ACTIVE,
    INACTIVE,
    UNDER_MAINTENANCE
}
