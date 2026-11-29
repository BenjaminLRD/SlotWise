package com.slotwise.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import com.slotwise.common.exception.BusinessRuleException;
import com.slotwise.common.exception.ConflictException;
import com.slotwise.identity.dto.ChangePasswordRequest;
import com.slotwise.identity.dto.RegisterRequest;
import com.slotwise.identity.dto.UserResponse;

@ExtendWith(MockitoExtension.class)
class UserServiceTest {

    private final PasswordEncoder encoder = new BCryptPasswordEncoder(4);

    @Mock
    private UserRepository users;

    private UserService service() {
        return new UserService(users, encoder);
    }

    @Test
    void registrationNormalizesEmailAndStoresOnlyAHash() {
        when(users.existsByEmail("alice@example.com")).thenReturn(false);
        when(users.saveAndFlush(any(User.class))).thenAnswer(call -> call.getArgument(0));

        UserResponse response = service().register(
                new RegisterRequest("  Alice Doe ", "  Alice@Example.COM ", "correct-horse-battery"));

        ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
        verify(users).saveAndFlush(saved.capture());
        User user = saved.getValue();
        assertThat(user.getEmail()).isEqualTo("alice@example.com");
        assertThat(user.getFullName()).isEqualTo("Alice Doe");
        assertThat(user.getStatus()).isEqualTo(UserStatus.ACTIVE);
        assertThat(user.getPasswordHash()).isNotEqualTo("correct-horse-battery").startsWith("$2");
        assertThat(encoder.matches("correct-horse-battery", user.getPasswordHash())).isTrue();
        assertThat(response.email()).isEqualTo("alice@example.com");
    }

    @Test
    void registrationRejectsAnEmailThatDiffersOnlyByCaseOrWhitespace() {
        when(users.existsByEmail("alice@example.com")).thenReturn(true);

        assertThatThrownBy(() -> service()
                .register(new RegisterRequest("Alice", " ALICE@example.com", "correct-horse-battery")))
                .isInstanceOf(ConflictException.class)
                .hasMessage(UserService.REGISTRATION_CONFLICT);
        verify(users, never()).saveAndFlush(any());
    }

    @Test
    void conflictMessageDoesNotEchoTheEmail() {
        assertThat(UserService.REGISTRATION_CONFLICT).doesNotContain("@");
    }

    @Test
    void changingThePasswordRequiresTheCurrentOne() {
        User user = existingUser("old-password-123");
        when(users.findById(user.getId())).thenReturn(Optional.of(user));
        String oldHash = user.getPasswordHash();

        assertThatThrownBy(() -> service()
                .changePassword(user.getId(), new ChangePasswordRequest("wrong-password", "new-password-456")))
                .isInstanceOf(BusinessRuleException.class);
        assertThat(user.getPasswordHash()).isEqualTo(oldHash);
    }

    @Test
    void changingThePasswordRejectsReusingTheCurrentOne() {
        User user = existingUser("old-password-123");
        when(users.findById(user.getId())).thenReturn(Optional.of(user));

        assertThatThrownBy(() -> service()
                .changePassword(user.getId(), new ChangePasswordRequest("old-password-123", "old-password-123")))
                .isInstanceOf(BusinessRuleException.class);
    }

    @Test
    void changingThePasswordStoresANewHash() {
        User user = existingUser("old-password-123");
        when(users.findById(user.getId())).thenReturn(Optional.of(user));
        String oldHash = user.getPasswordHash();

        service().changePassword(user.getId(), new ChangePasswordRequest("old-password-123", "new-password-456"));

        assertThat(user.getPasswordHash()).isNotEqualTo(oldHash).startsWith("$2");
        assertThat(encoder.matches("new-password-456", user.getPasswordHash())).isTrue();
    }

    @Test
    void userResponseHasNoPasswordRelatedComponent() {
        assertThat(UserResponse.class.getRecordComponents())
                .extracting(component -> component.getName().toLowerCase())
                .noneMatch(name -> name.contains("password") || name.contains("hash"));
    }

    private User existingUser(String password) {
        User user = new User("alice@example.com", "Alice", encoder.encode(password));
        ReflectionTestUtils.setField(user, "id", UUID.randomUUID());
        return user;
    }
}
