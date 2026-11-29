package com.slotwise.waitlist.dto;

/** {@code replayed} is true when the user was already waiting for exactly this interval (nothing new was created). */
public record JoinResult(WaitlistEntryResponse entry, boolean replayed) {
}
