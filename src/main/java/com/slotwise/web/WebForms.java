package com.slotwise.web;

import com.slotwise.identity.ValidPassword;
import com.slotwise.identity.dto.ChangePasswordRequest;
import com.slotwise.identity.dto.RegisterRequest;
import com.slotwise.identity.dto.UpdateProfileRequest;
import com.slotwise.organization.Role;
import com.slotwise.organization.dto.AddMemberRequest;
import com.slotwise.organization.dto.CreateOrganizationRequest;
import com.slotwise.organization.dto.UpdateOrganizationRequest;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Mutable form-backing beans for the Thymeleaf pages (data binding with {@code th:field} needs bean
 * accessors). They carry the same validation as the API request records and are converted to those records,
 * so the service layer sees one input type. They contain only the fields the user may submit.
 */
final class WebForms {

    private WebForms() {
    }

    static class RegisterForm {
        @NotBlank @Size(max = 100) private String fullName;
        @NotBlank @Email @Size(max = 254) private String email;
        @NotBlank @ValidPassword private String password;

        RegisterRequest toRequest() {
            return new RegisterRequest(fullName, email, password);
        }

        public String getFullName() { return fullName; }
        public void setFullName(String fullName) { this.fullName = fullName; }
        public String getEmail() { return email; }
        public void setEmail(String email) { this.email = email == null ? null : email.strip(); }
        public String getPassword() { return password; }
        public void setPassword(String password) { this.password = password; }
    }

    static class ProfileForm {
        @NotBlank @Size(max = 100) private String fullName;

        UpdateProfileRequest toRequest() {
            return new UpdateProfileRequest(fullName);
        }

        public String getFullName() { return fullName; }
        public void setFullName(String fullName) { this.fullName = fullName; }
    }

    static class PasswordForm {
        @NotBlank @Size(max = 200) private String currentPassword;
        @NotBlank @ValidPassword private String newPassword;

        ChangePasswordRequest toRequest() {
            return new ChangePasswordRequest(currentPassword, newPassword);
        }

        public String getCurrentPassword() { return currentPassword; }
        public void setCurrentPassword(String currentPassword) { this.currentPassword = currentPassword; }
        public String getNewPassword() { return newPassword; }
        public void setNewPassword(String newPassword) { this.newPassword = newPassword; }
    }

    static class OrganizationForm {
        @NotBlank @Size(max = 120) private String name;
        @NotBlank @Size(min = 3, max = 63)
        @Pattern(regexp = "^[a-z0-9]+(-[a-z0-9]+)*$",
                message = "must use lower-case letters, digits and single hyphens (e.g. north-campus-labs)")
        private String slug;
        @Size(max = 1000) private String description;

        CreateOrganizationRequest toCreateRequest() {
            return new CreateOrganizationRequest(name, slug, description);
        }

        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public String getSlug() { return slug; }
        public void setSlug(String slug) { this.slug = slug; }
        public String getDescription() { return description; }
        public void setDescription(String description) { this.description = description; }
    }

    /** The slug is immutable, so editing has its own form. */
    static class OrganizationEditForm {
        @NotBlank @Size(max = 120) private String name;
        @Size(max = 1000) private String description;

        UpdateOrganizationRequest toRequest() {
            return new UpdateOrganizationRequest(name, description == null ? "" : description);
        }

        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public String getDescription() { return description; }
        public void setDescription(String description) { this.description = description; }
    }

    static class AddMemberForm {
        @NotBlank @Email @Size(max = 254) private String email;
        @NotNull private Role role = Role.USER;

        AddMemberRequest toRequest() {
            return new AddMemberRequest(email, role);
        }

        public String getEmail() { return email; }
        public void setEmail(String email) { this.email = email == null ? null : email.strip(); }
        public Role getRole() { return role; }
        public void setRole(Role role) { this.role = role; }
    }
}
