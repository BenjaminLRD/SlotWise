package com.slotwise.web;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.slotwise.common.exception.ApplicationException;
import com.slotwise.identity.AccountUserDetails;
import com.slotwise.identity.SessionCredentialRefresh;
import com.slotwise.identity.UserService;
import com.slotwise.identity.dto.UserResponse;
import com.slotwise.organization.OrganizationService;
import com.slotwise.web.WebForms.PasswordForm;
import com.slotwise.web.WebForms.ProfileForm;

import jakarta.validation.Valid;

@Controller
class ProfilePageController {

    private final UserService users;
    private final SessionCredentialRefresh sessions;
    private final OrganizationService organizations;

    ProfilePageController(UserService users, OrganizationService organizations, SessionCredentialRefresh sessions) {
        this.sessions = sessions;
        this.users = users;
        this.organizations = organizations;
    }

    @GetMapping("/profile")
    String profile(@AuthenticationPrincipal AccountUserDetails principal, Model model) {
        UserResponse profile = users.getProfile(principal.id());
        if (!model.containsAttribute("profileForm")) {
            ProfileForm form = new ProfileForm();
            form.setFullName(profile.fullName());
            model.addAttribute("profileForm", form);
        }
        return view(principal, model, profile);
    }

    @PostMapping("/profile")
    String updateProfile(@AuthenticationPrincipal AccountUserDetails principal,
            @Valid @ModelAttribute("profileForm") ProfileForm form, BindingResult errors, Model model,
            RedirectAttributes redirect) {
        if (errors.hasErrors()) {
            return view(principal, model, users.getProfile(principal.id()));
        }
        users.updateProfile(principal.id(), form.toRequest());
        redirect.addFlashAttribute("success", "Profile updated.");
        return "redirect:/profile";
    }

    @PostMapping("/profile/password")
    String changePassword(@AuthenticationPrincipal AccountUserDetails principal,
            @Valid @ModelAttribute("passwordForm") PasswordForm form, BindingResult errors, Model model,
            RedirectAttributes redirect, jakarta.servlet.http.HttpServletRequest request,
            jakarta.servlet.http.HttpServletResponse response) {
        if (!errors.hasErrors()) {
            try {
                users.changePassword(principal.id(), form.toRequest());
                // every OTHER session of this user ends; this one continues with the new credentials and a new session id
                sessions.rebind(principal.id(), request, response);
                redirect.addFlashAttribute("success", "Password changed.");
                return "redirect:/profile";
            } catch (ApplicationException ex) {
                errors.reject("password.rule", ex.getMessage());
            }
        }
        UserResponse profile = users.getProfile(principal.id());
        ProfileForm profileForm = new ProfileForm();
        profileForm.setFullName(profile.fullName());
        model.addAttribute("profileForm", profileForm);
        return view(principal, model, profile);
    }

    private String view(AccountUserDetails principal, Model model, UserResponse profile) {
        model.addAttribute("profile", profile);
        model.addAttribute("memberships", organizations.listMemberships(principal.id()));
        if (!model.containsAttribute("passwordForm")) {
            model.addAttribute("passwordForm", new PasswordForm());
        }
        return "profile";
    }
}
