package com.slotwise.identity.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** The only user-editable profile field. Email and status deliberately cannot be changed here. */
public record UpdateProfileRequest(@NotBlank @Size(max = 100) String fullName) {
}
