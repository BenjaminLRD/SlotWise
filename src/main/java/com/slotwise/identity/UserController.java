package com.slotwise.identity;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.slotwise.identity.dto.ChangePasswordRequest;
import com.slotwise.identity.dto.UpdateProfileRequest;
import com.slotwise.identity.dto.UserResponse;

import jakarta.validation.Valid;

/**
 * Only "me" endpoints exist: there is deliberately no way to address another user's profile by id, so a
 * user's private data cannot be reached by guessing identifiers.
 */
@RestController
@RequestMapping("/api/v1/users/me")
class UserController {

    private final UserService users;
    private final SessionCredentialRefresh sessions;

    UserController(UserService users, SessionCredentialRefresh sessions) {
        this.users = users;
        this.sessions = sessions;
    }

    @GetMapping
    UserResponse me(@AuthenticationPrincipal AccountUserDetails principal) {
        return users.getProfile(principal.id());
    }

    @PatchMapping
    UserResponse update(@AuthenticationPrincipal AccountUserDetails principal,
            @Valid @RequestBody UpdateProfileRequest request) {
        return users.updateProfile(principal.id(), request);
    }

    @PostMapping("/change-password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void changePassword(@AuthenticationPrincipal AccountUserDetails principal,
            @Valid @RequestBody ChangePasswordRequest request, jakarta.servlet.http.HttpServletRequest httpRequest,
            jakarta.servlet.http.HttpServletResponse httpResponse) {
        users.changePassword(principal.id(), request);
        // every OTHER session of this user ends; this one continues with the new credentials and a new session id
        sessions.rebind(principal.id(), httpRequest, httpResponse);
    }
}
