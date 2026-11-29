package com.slotwise.identity;

public enum UserStatus {
    ACTIVE,
    /** The account can no longer sign in and existing sessions are terminated on their next request. */
    DISABLED
}
