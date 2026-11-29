package com.slotwise.identity;

import java.util.UUID;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.slotwise.common.exception.BusinessRuleException;
import com.slotwise.common.exception.ConflictException;
import com.slotwise.common.exception.NotFoundException;
import com.slotwise.identity.dto.ChangePasswordRequest;
import com.slotwise.identity.dto.RegisterRequest;
import com.slotwise.identity.dto.UpdateProfileRequest;
import com.slotwise.identity.dto.UserResponse;

@Service
public class UserService {

    /** Deliberately vague: it must not confirm which part of the registration clashed. */
    static final String REGISTRATION_CONFLICT =
            "Registration could not be completed. If you already have an account, sign in instead.";

    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;

    public UserService(UserRepository users, PasswordEncoder passwordEncoder) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
    }

    @Transactional
    public UserResponse register(RegisterRequest request) {
        String email = EmailNormalizer.normalize(request.email());
        if (users.existsByEmail(email)) {
            throw new ConflictException(REGISTRATION_CONFLICT);
        }
        User user = new User(email, request.fullName().strip(), passwordEncoder.encode(request.password()));
        // Flush so that a concurrent duplicate surfaces here as a constraint violation (-> 409).
        return UserResponse.from(users.saveAndFlush(user));
    }

    @Transactional(readOnly = true)
    public UserResponse getProfile(UUID userId) {
        return UserResponse.from(load(userId));
    }

    @Transactional
    public UserResponse updateProfile(UUID userId, UpdateProfileRequest request) {
        User user = load(userId);
        user.changeFullName(request.fullName().strip());
        return UserResponse.from(users.saveAndFlush(user));
    }

    @Transactional
    public void changePassword(UUID userId, ChangePasswordRequest request) {
        User user = load(userId);
        if (!passwordEncoder.matches(request.currentPassword(), user.getPasswordHash())) {
            throw new BusinessRuleException("The current password is incorrect.");
        }
        if (passwordEncoder.matches(request.newPassword(), user.getPasswordHash())) {
            throw new BusinessRuleException("The new password must differ from the current password.");
        }
        user.changePasswordHash(passwordEncoder.encode(request.newPassword()));
    }

    private User load(UUID userId) {
        return users.findById(userId).orElseThrow(() -> new NotFoundException("User not found."));
    }
}
