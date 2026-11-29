package com.slotwise.web;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

import com.slotwise.identity.AccountUserDetails;
import com.slotwise.organization.OrganizationService;

@Controller
class DashboardController {

    private final OrganizationService organizations;

    DashboardController(OrganizationService organizations) {
        this.organizations = organizations;
    }

    @GetMapping("/dashboard")
    String dashboard(@AuthenticationPrincipal AccountUserDetails principal, Model model) {
        model.addAttribute("memberships", organizations.listMemberships(principal.id()));
        return "dashboard";
    }
}
