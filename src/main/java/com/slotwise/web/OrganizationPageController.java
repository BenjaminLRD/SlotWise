package com.slotwise.web;

import java.util.UUID;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.slotwise.common.exception.ApplicationException;
import com.slotwise.common.exception.ConflictException;
import com.slotwise.identity.AccountUserDetails;
import com.slotwise.organization.MembershipService;
import com.slotwise.organization.MembershipStatus;
import com.slotwise.organization.OrganizationService;
import com.slotwise.organization.Role;
import com.slotwise.organization.dto.OrganizationResponse;
import com.slotwise.web.WebForms.AddMemberForm;
import com.slotwise.web.WebForms.OrganizationEditForm;
import com.slotwise.web.WebForms.OrganizationForm;

import jakarta.validation.Valid;

/**
 * Organization pages. The organization id comes from the URL but is never trusted: each service call
 * re-checks the caller's membership and role. Hiding links in templates is cosmetic only.
 */
@Controller
class OrganizationPageController {

    private final OrganizationService organizations;
    private final MembershipService memberships;

    OrganizationPageController(OrganizationService organizations, MembershipService memberships) {
        this.organizations = organizations;
        this.memberships = memberships;
    }

    @GetMapping("/organizations/new")
    String newForm(Model model) {
        model.addAttribute("form", new OrganizationForm());
        return "organization-new";
    }

    @PostMapping("/organizations")
    String create(@AuthenticationPrincipal AccountUserDetails principal,
            @Valid @ModelAttribute("form") OrganizationForm form, BindingResult errors, RedirectAttributes redirect) {
        if (errors.hasErrors()) {
            return "organization-new";
        }
        try {
            OrganizationResponse created = organizations.create(principal.id(), form.toCreateRequest());
            redirect.addFlashAttribute("success", "Organization created. You are its administrator.");
            return "redirect:/organizations/" + created.id();
        } catch (ConflictException ex) {
            errors.rejectValue("slug", "slug.taken", ex.getMessage());
            return "organization-new";
        }
    }

    @GetMapping("/organizations/{organizationId}")
    String overview(@PathVariable UUID organizationId, Model model) {
        OrganizationResponse organization = organizations.get(organizationId);
        model.addAttribute("organization", organization);
        model.addAttribute("isAdmin", organization.myRole() == Role.ADMIN);
        model.addAttribute("hasCampus", com.slotwise.campus.CampusMapCatalog.forOrganization(organization.slug()).isPresent());
        if (!model.containsAttribute("editForm")) {
            OrganizationEditForm edit = new OrganizationEditForm();
            edit.setName(organization.name());
            edit.setDescription(organization.description());
            model.addAttribute("editForm", edit);
        }
        return "organization";
    }

    @PostMapping("/organizations/{organizationId}")
    String update(@PathVariable UUID organizationId, @Valid @ModelAttribute("editForm") OrganizationEditForm form,
            BindingResult errors, Model model, RedirectAttributes redirect) {
        if (errors.hasErrors()) {
            return overview(organizationId, model);
        }
        organizations.update(organizationId, form.toRequest());
        redirect.addFlashAttribute("success", "Organization updated.");
        return "redirect:/organizations/" + organizationId;
    }

    @GetMapping("/organizations/{organizationId}/members")
    String members(@AuthenticationPrincipal AccountUserDetails principal, @PathVariable UUID organizationId,
            @RequestParam(defaultValue = "0") int page, Model model) {
        model.addAttribute("organization", organizations.get(organizationId));
        model.addAttribute("result", memberships.listMembers(organizationId, page, MEMBERS_PER_PAGE));
        model.addAttribute("roles", Role.values());
        model.addAttribute("selfId", principal.id());
        if (!model.containsAttribute("addForm")) {
            model.addAttribute("addForm", new AddMemberForm());
        }
        return "organization-members";
    }

    @PostMapping("/organizations/{organizationId}/members")
    String addMember(@AuthenticationPrincipal AccountUserDetails principal, @PathVariable UUID organizationId,
            @Valid @ModelAttribute("addForm") AddMemberForm form, BindingResult errors, Model model,
            RedirectAttributes redirect) {
        if (errors.hasErrors()) {
            return members(principal, organizationId, 0, model);
        }
        return act(organizationId, 0, redirect, "Member added.",
                () -> memberships.addMember(organizationId, form.toRequest()));
    }

    @PostMapping("/organizations/{organizationId}/members/{userId}/role")
    String changeRole(@PathVariable UUID organizationId, @PathVariable UUID userId, @RequestParam Role role,
            @RequestParam(defaultValue = "0") int page, RedirectAttributes redirect) {
        return act(organizationId, page, redirect, "Role updated.", () -> memberships.changeRole(organizationId, userId, role));
    }

    @PostMapping("/organizations/{organizationId}/members/{userId}/status")
    String changeStatus(@PathVariable UUID organizationId, @PathVariable UUID userId,
            @RequestParam MembershipStatus status, @RequestParam(defaultValue = "0") int page, RedirectAttributes redirect) {
        return act(organizationId, page, redirect, "Membership updated.",
                () -> memberships.changeStatus(organizationId, userId, status));
    }

    @PostMapping("/organizations/{organizationId}/members/{userId}/remove")
    String remove(@PathVariable UUID organizationId, @PathVariable UUID userId,
            @RequestParam(defaultValue = "0") int page, RedirectAttributes redirect) {
        return act(organizationId, page, redirect, "Member removed.", () -> memberships.remove(organizationId, userId));
    }

    /** Runs a membership action; business-rule failures become a message on the members page. */
    private static String act(UUID organizationId, int page, RedirectAttributes redirect, String success, Runnable action) {
        try {
            action.run();
            redirect.addFlashAttribute("success", success);
        } catch (ApplicationException ex) {
            redirect.addFlashAttribute("error", ex.getMessage());
        }
        // come back to the page the administrator was on
        return "redirect:/organizations/" + organizationId + "/members" + (page > 0 ? "?page=" + page : "");
    }

    private static final int MEMBERS_PER_PAGE = 20;
}
