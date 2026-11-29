package com.slotwise.identity.dto;

import com.slotwise.identity.ValidPassword;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ChangePasswordRequest(
        @NotBlank @Size(max = 200) String currentPassword,
        @NotBlank @ValidPassword String newPassword) {
}
