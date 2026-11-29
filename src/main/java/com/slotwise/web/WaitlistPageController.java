package com.slotwise.web;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.UUID;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.slotwise.campus.ResourceNotices;
import com.slotwise.common.exception.ApplicationException;
import com.slotwise.organization.OrganizationService;
import com.slotwise.organization.Role;
import com.slotwise.organization.dto.OrganizationResponse;
import com.slotwise.resource.ResourceService;
import com.slotwise.resource.dto.ResourceResponse;
import com.slotwise.waitlist.WaitlistProperties;
import com.slotwise.waitlist.WaitlistService;
import com.slotwise.waitlist.WaitlistView;
import com.slotwise.waitlist.dto.AcceptResult;
import com.slotwise.waitlist.dto.JoinResult;
import com.slotwise.waitlist.dto.JoinWaitlistRequest;
import com.slotwise.waitlist.dto.WaitlistEntryResponse;
import com.slotwise.web.WaitlistForms.JoinForm;

import jakarta.validation.Valid;

/**
 * Waitlist pages. A thin layer over {@link WaitlistService}: ownership, tenant, rules and every state change are
 * decided there. The queue page for managers shows no personal data because the service does not return any.
 */
@Controller
class WaitlistPageController {

    private static final int PAGE_SIZE = 10;

    private final WaitlistService waitlist;
    private final ResourceNotices notices;
    private final ResourceService resources;
    private final OrganizationService organizations;
    private final WaitlistProperties properties;
    private final Clock clock;

    WaitlistPageController(ResourceNotices notices, WaitlistService waitlist, ResourceService resources, OrganizationService organizations,
            WaitlistProperties properties, Clock clock) {
        this.notices = notices;
        this.waitlist = waitlist;
        this.resources = resources;
        this.organizations = organizations;
        this.properties = properties;
        this.clock = clock;
    }

    // ---- the user's own entries ---------------------------------------------------------------------

    @GetMapping("/waitlist")
    String mine(@RequestParam(required = false) WaitlistView view, @RequestParam(defaultValue = "0") int page,
            Model model) {
        WaitlistView shown = view == null ? WaitlistView.ACTIVE : view;
        var result = waitlist.listMine(shown, page, PAGE_SIZE);
        model.addAttribute("result", result);
        model.addAttribute("simulated", notices.among(result.content().stream().map(WaitlistEntryResponse::resourceId).toList()));
        model.addAttribute("view", shown);
        model.addAttribute("views", WaitlistView.values());
        return "waitlist";
    }

    @GetMapping("/waitlist/{entryId}")
    String detail(@PathVariable UUID entryId, Model model) {
        WaitlistEntryResponse entry = waitlist.get(entryId);
        model.addAttribute("entry", entry);
        if (entry.offerExpiresAt() != null && entry.canAccept()) {
            model.addAttribute("minutesLeft",
                    Math.max(0, Duration.between(clock.instant(), entry.offerExpiresAt()).toMinutes()));
        }
        return "waitlist-entry";
    }

    @PostMapping("/waitlist/{entryId}/accept")
    String accept(@PathVariable UUID entryId, RedirectAttributes redirect) {
        try {
            AcceptResult result = waitlist.accept(entryId);
            redirect.addFlashAttribute("success", notices.acceptedMessage(
                    notices.isSimulatedResource(result.reservation().resourceId()), result.replayed()));
            return "redirect:/reservations/" + result.reservation().id();
        } catch (ApplicationException ex) {
            redirect.addFlashAttribute("error", ex.getMessage());
            return "redirect:/waitlist/" + entryId;
        }
    }

    @PostMapping("/waitlist/{entryId}/decline")
    String decline(@PathVariable UUID entryId, RedirectAttributes redirect) {
        try {
            waitlist.decline(entryId);
            redirect.addFlashAttribute("success", "Offer declined. The time goes to the next person in line.");
        } catch (ApplicationException ex) {
            redirect.addFlashAttribute("error", ex.getMessage());
        }
        return "redirect:/waitlist/" + entryId;
    }

    @PostMapping("/waitlist/{entryId}/cancel")
    String cancel(@PathVariable UUID entryId, RedirectAttributes redirect) {
        try {
            waitlist.cancel(entryId);
            redirect.addFlashAttribute("success", "You left the waitlist for this time.");
        } catch (ApplicationException ex) {
            redirect.addFlashAttribute("error", ex.getMessage());
        }
        return "redirect:/waitlist/" + entryId;
    }

    // ---- joining ------------------------------------------------------------------------------------

    @GetMapping("/resources/{resourceId}/waitlist/join")
    String joinForm(@PathVariable UUID resourceId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.TIME) LocalTime start,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.TIME) LocalTime end,
            Model model) {
        prepareJoin(resourceId, model);
        JoinForm form = new JoinForm();
        form.setDate(date);
        form.setStart(start);
        form.setEnd(end);
        model.addAttribute("form", form);
        return "waitlist-join";
    }

    @PostMapping("/resources/{resourceId}/waitlist/join")
    String join(@PathVariable UUID resourceId, @Valid @ModelAttribute("form") JoinForm form, BindingResult errors,
            Model model, RedirectAttributes redirect) {
        if (!errors.hasErrors()) {
            try {
                JoinResult result = waitlist.join(resourceId, new JoinWaitlistRequest(form.startText(), form.endText()));
                redirect.addFlashAttribute("success", result.replayed()
                        ? "You were already waiting for this time; here is your entry."
                        : "You are on the waitlist. If the time frees up you will be offered it and have a short while to accept.");
                return "redirect:/waitlist/" + result.entry().id();
            } catch (ApplicationException ex) {
                model.addAttribute("error", ex.getMessage());
            }
        }
        prepareJoin(resourceId, model);
        return "waitlist-join";
    }

    // ---- managers -----------------------------------------------------------------------------------

    @GetMapping("/resources/{resourceId}/waitlist")
    String queue(@PathVariable UUID resourceId, @RequestParam(required = false) WaitlistView view,
            @RequestParam(defaultValue = "0") int page, Model model) {
        header(resourceId, model);
        WaitlistView shown = view == null ? WaitlistView.ACTIVE : view;
        model.addAttribute("result", waitlist.listForResource(resourceId, shown, page, PAGE_SIZE));
        model.addAttribute("view", shown);
        model.addAttribute("views", WaitlistView.values());
        return "resource-waitlist";
    }

    private void prepareJoin(UUID resourceId, Model model) {
        ResourceResponse resource = header(resourceId, model);
        model.addAttribute("timeZone", resource.timeZone());
        model.addAttribute("offerMinutes", properties.offerDuration().toMinutes());
    }

    private ResourceResponse header(UUID resourceId, Model model) {
        ResourceResponse resource = resources.get(resourceId);
        OrganizationResponse organization = organizations.get(resource.organizationId());
        model.addAttribute("resource", resource);
        model.addAttribute("organization", organization);
        model.addAttribute("canManage", resource.canManage());
        model.addAttribute("isAdmin", organization.myRole() == Role.ADMIN);
        return resource;
    }
}
