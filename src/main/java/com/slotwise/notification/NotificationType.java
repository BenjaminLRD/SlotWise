package com.slotwise.notification;

public enum NotificationType {
    /** A waitlist offer is waiting for the user to accept it. */
    WAITLIST_OFFER,
    /** An offer ran out before it was accepted. */
    WAITLIST_OFFER_EXPIRED,
    /** A waiting request can no longer be satisfied (rules, schedule, access or resource state changed). */
    WAITLIST_INELIGIBLE,
    /** A waiting request was closed because its start time came too close or passed. */
    WAITLIST_REQUEST_EXPIRED
}
