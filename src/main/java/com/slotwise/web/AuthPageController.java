package com.slotwise.web;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;

import com.slotwise.common.exception.ConflictException;
import com.slotwise.identity.AccountUserDetails;
import com.slotwise.identity.UserService;
import com.slotwise.web.WebForms.RegisterForm;

import jakarta.validation.Valid;

/** Login and registration pages. The login POST itself is processed by Spring Security's filter chain. */
@Controller
class AuthPageController {

    private final UserService users;

    AuthPageController(UserService users) {
        this.users = users;
    }

    @GetMapping("/login")
    String login(@AuthenticationPrincipal AccountUserDetails principal) {
        return principal != null ? "redirect:/dashboard" : "login";
    }

    @GetMapping("/register")
    String registerForm(@AuthenticationPrincipal AccountUserDetails principal, Model model) {
        if (principal != null) {
            return "redirect:/dashboard";
        }
        model.addAttribute("form", new RegisterForm());
        return "register";
    }

    @PostMapping("/register")
    String register(@Valid @ModelAttribute("form") RegisterForm form, BindingResult errors) {
        if (errors.hasErrors()) {
            return "register";
        }
        try {
            users.register(form.toRequest());
        } catch (ConflictException ex) {
            errors.reject("registration.conflict", ex.getMessage());
            return "register";
        }
        return "redirect:/login?registered";
    }
}
