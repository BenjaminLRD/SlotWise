package com.slotwise.web;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.AccessDeniedException;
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
import com.slotwise.organization.OrganizationService;
import com.slotwise.organization.Role;
import com.slotwise.organization.dto.OrganizationResponse;
import com.slotwise.resource.AvailabilityService;
import com.slotwise.resource.MaintenanceService;
import com.slotwise.resource.ResourceManagerService;
import com.slotwise.resource.ResourceSearch;
import com.slotwise.resource.ResourceService;
import com.slotwise.resource.ResourceStatus;
import com.slotwise.resource.ScheduleService;
import com.slotwise.resource.ValidTimeZoneValidator;
import com.slotwise.resource.dto.ResourceResponse;
import com.slotwise.web.ResourceForms.AssignForm;
import com.slotwise.web.ResourceForms.MaintenanceForm;
import com.slotwise.web.ResourceForms.ResourceForm;
import com.slotwise.web.ResourceForms.ScheduleForm;

import jakarta.validation.Valid;

/**
 * Resource pages. Like the other page controllers this is a thin composition layer: ids in URLs are never
 * trusted, every service call re-authorizes, and which buttons a template shows is cosmetic only.
 */
@Controller
class ResourcePageController {

    private static final int PAGE_SIZE = 12;
    private static final List<String> ZONES = ZoneId.getAvailableZoneIds().stream()
            .filter(ValidTimeZoneValidator::isValid).sorted().toList();

    private final OrganizationService organizations;
    private final ResourceService resources;
    private final ResourceManagerService managers;
    private final ScheduleService schedules;
    private final MaintenanceService maintenance;
    private final AvailabilityService availability;

    ResourcePageController(OrganizationService organizations, ResourceService resources,
            ResourceManagerService managers, ScheduleService schedules, MaintenanceService maintenance,
            AvailabilityService availability) {
        this.organizations = organizations;
        this.resources = resources;
        this.managers = managers;
        this.schedules = schedules;
        this.maintenance = maintenance;
        this.availability = availability;
    }

    // ---- discovery ------------------------------------------------------------------------------

    @GetMapping("/organizations/{organizationId}/resources")
    String list(@PathVariable UUID organizationId, @RequestParam(required = false) String category,
            @RequestParam(required = false) String location, @RequestParam(required = false) Integer minCapacity,
            @RequestParam(required = false) ResourceStatus status,
            @RequestParam(defaultValue = "false") boolean manageable, @RequestParam(defaultValue = "0") int page,
            Model model) {
        OrganizationResponse organization = organizations.get(organizationId);
        model.addAttribute("organization", organization);
        model.addAttribute("isAdmin", organization.myRole() == Role.ADMIN);
        model.addAttribute("result", resources.search(
                new ResourceSearch(organizationId, category, location, minCapacity, status, manageable), page, PAGE_SIZE));
        model.addAttribute("categories", resources.categories(organizationId));
        model.addAttribute("statuses", ResourceStatus.values());
        model.addAttribute("fCategory", category);
        model.addAttribute("fLocation", location);
        model.addAttribute("fMinCapacity", minCapacity);
        model.addAttribute("fStatus", status);
        model.addAttribute("fManageable", manageable);
        return "resources";
    }

    @GetMapping("/resources/{resourceId}")
    String detail(@PathVariable UUID resourceId, Model model) {
        ResourceResponse resource = loadHeader(resourceId, model);
        model.addAttribute("schedule", schedules.get(resourceId));
        model.addAttribute("statuses", ResourceStatus.values());
        if (resource.canManage()) {
            model.addAttribute("managerList", managers.list(resourceId));
            model.addAttribute("upcoming", maintenance.upcoming(resourceId, 5));
        }
        return "resource";
    }

    @GetMapping("/resources/{resourceId}/availability")
    String availability(@PathVariable UUID resourceId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            Model model) {
        loadHeader(resourceId, model);
        model.addAttribute("availability", availability.availability(resourceId, date));
        return "resource-availability";
    }

    // ---- create / edit --------------------------------------------------------------------------

    @GetMapping("/organizations/{organizationId}/resources/new")
    String newForm(@PathVariable UUID organizationId, Model model) {
        prepareCreate(organizationId, model);
        ResourceForm form = new ResourceForm();
        form.setTimeZone(organizations.get(organizationId).timeZone()); // the campus's zone is the default
        model.addAttribute("form", form);
        return "resource-form";
    }

    @PostMapping("/organizations/{organizationId}/resources")
    String create(@PathVariable UUID organizationId, @Valid @ModelAttribute("form") ResourceForm form,
            BindingResult errors, Model model, RedirectAttributes redirect) {
        if (errors.hasErrors()) {
            prepareCreate(organizationId, model);
            return "resource-form";
        }
        try {
            ResourceResponse created = resources.create(organizationId, form.toCreateRequest());
            redirect.addFlashAttribute("success",
                    "Resource created. It is closed every day until you set its weekly schedule.");
            return "redirect:/resources/" + created.id();
        } catch (ConflictException ex) {
            errors.rejectValue("name", "name.taken", ex.getMessage());
            prepareCreate(organizationId, model);
            return "resource-form";
        }
    }

    @GetMapping("/resources/{resourceId}/edit")
    String editForm(@PathVariable UUID resourceId, Model model) {
        ResourceResponse resource = prepareEdit(resourceId, model);
        model.addAttribute("form", ResourceForm.from(resource));
        return "resource-form";
    }

    @PostMapping("/resources/{resourceId}")
    String update(@PathVariable UUID resourceId, @Valid @ModelAttribute("form") ResourceForm form,
            BindingResult errors, Model model, RedirectAttributes redirect) {
        if (errors.hasErrors()) {
            prepareEdit(resourceId, model);
            return "resource-form";
        }
        try {
            resources.update(resourceId, form.toUpdateRequest());
            redirect.addFlashAttribute("success", "Resource updated.");
            return "redirect:/resources/" + resourceId;
        } catch (ConflictException ex) {
            errors.rejectValue("name", "name.taken", ex.getMessage());
            prepareEdit(resourceId, model);
            return "resource-form";
        }
    }

    @PostMapping("/resources/{resourceId}/status")
    String changeStatus(@PathVariable UUID resourceId, @RequestParam ResourceStatus status,
            RedirectAttributes redirect) {
        return act("redirect:/resources/" + resourceId, redirect, "Status changed to " + status + ".",
                () -> resources.changeStatus(resourceId, status));
    }

    // ---- schedule -------------------------------------------------------------------------------

    @GetMapping("/resources/{resourceId}/schedule")
    String schedule(@PathVariable UUID resourceId, Model model) {
        loadHeader(resourceId, model);
        var schedule = schedules.get(resourceId);
        model.addAttribute("schedule", schedule);
        if (!model.containsAttribute("form")) {
            model.addAttribute("form", ScheduleForm.from(schedule));
        }
        model.addAttribute("days", java.time.DayOfWeek.values());
        return "resource-schedule";
    }

    @PostMapping("/resources/{resourceId}/schedule")
    String saveSchedule(@PathVariable UUID resourceId, @ModelAttribute("form") ScheduleForm form, Model model,
            RedirectAttributes redirect) {
        try {
            schedules.replace(resourceId, form.toRequest());
            redirect.addFlashAttribute("success", "Weekly schedule saved.");
            return "redirect:/resources/" + resourceId + "/schedule";
        } catch (ApplicationException ex) {
            model.addAttribute("error", ex.getMessage());
            return schedule(resourceId, model);
        }
    }

    // ---- maintenance ----------------------------------------------------------------------------

    @GetMapping("/resources/{resourceId}/maintenance")
    String maintenance(@PathVariable UUID resourceId, @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "true") boolean includeCancelled, Model model) {
        loadHeader(resourceId, model);
        model.addAttribute("result", maintenance.list(resourceId, includeCancelled, page, 15));
        model.addAttribute("includeCancelled", includeCancelled);
        if (!model.containsAttribute("form")) {
            model.addAttribute("form", new MaintenanceForm());
        }
        return "resource-maintenance";
    }

    @PostMapping("/resources/{resourceId}/maintenance")
    String createMaintenance(@PathVariable UUID resourceId, @Valid @ModelAttribute("form") MaintenanceForm form,
            BindingResult errors, Model model, RedirectAttributes redirect) {
        if (errors.hasErrors()) {
            return maintenance(resourceId, 0, true, model);
        }
        try {
            maintenance.create(resourceId, form.toCreateRequest());
            redirect.addFlashAttribute("success", "Maintenance period scheduled.");
            return "redirect:/resources/" + resourceId + "/maintenance";
        } catch (com.slotwise.resource.MaintenanceConflictException ex) {
            // refused because reservations are in the way: say so plainly, list the time ranges, keep the typed input
            model.addAttribute("error", "The maintenance period was not scheduled: it overlaps existing reservations.");
            model.addAttribute("conflictCount", ex.total());
            model.addAttribute("conflicts", ex.conflicts().stream().map(c -> c.label()).toList());
            return maintenance(resourceId, 0, true, model);
        } catch (ApplicationException ex) {
            model.addAttribute("error", ex.getMessage());
            return maintenance(resourceId, 0, true, model);
        }
    }

    @PostMapping("/resources/{resourceId}/maintenance/{maintenanceId}")
    String updateMaintenance(@PathVariable UUID resourceId, @PathVariable UUID maintenanceId,
            @ModelAttribute("editForm") MaintenanceForm form, RedirectAttributes redirect) {
        return act("redirect:/resources/" + resourceId + "/maintenance", redirect, "Maintenance period updated.",
                () -> maintenance.update(resourceId, maintenanceId, form.toUpdateRequest()));
    }

    @PostMapping("/resources/{resourceId}/maintenance/{maintenanceId}/cancel")
    String cancelMaintenance(@PathVariable UUID resourceId, @PathVariable UUID maintenanceId,
            RedirectAttributes redirect) {
        return act("redirect:/resources/" + resourceId + "/maintenance", redirect, "Maintenance period cancelled.",
                () -> maintenance.cancel(resourceId, maintenanceId));
    }

    // ---- managers -------------------------------------------------------------------------------

    /** The assignment form offers this many candidates (by name); a larger pool is stated on the page. */
    private static final int ELIGIBLE_SHOWN = 100;

    @GetMapping("/resources/{resourceId}/managers")
    String managers(@PathVariable UUID resourceId, Model model) {
        loadHeader(resourceId, model);
        model.addAttribute("managerList", managers.list(resourceId));
        if (Boolean.TRUE.equals(model.getAttribute("isAdmin"))) {
            var eligible = managers.eligibleManagers(resourceId, 0, ELIGIBLE_SHOWN);
            model.addAttribute("eligible", eligible.content());
            model.addAttribute("eligibleTotal", eligible.totalElements());
        }
        if (!model.containsAttribute("form")) {
            model.addAttribute("form", new AssignForm());
        }
        return "resource-managers";
    }

    @PostMapping("/resources/{resourceId}/managers")
    String assign(@PathVariable UUID resourceId, @ModelAttribute("form") AssignForm form,
            RedirectAttributes redirect) {
        if (form.getUserId() == null) {
            redirect.addFlashAttribute("error", "Choose a member to assign.");
            return "redirect:/resources/" + resourceId + "/managers";
        }
        return act("redirect:/resources/" + resourceId + "/managers", redirect, "Manager assigned.",
                () -> managers.assign(resourceId, form.getUserId()));
    }

    @PostMapping("/resources/{resourceId}/managers/{userId}/remove")
    String unassign(@PathVariable UUID resourceId, @PathVariable UUID userId, RedirectAttributes redirect) {
        return act("redirect:/resources/" + resourceId + "/managers", redirect, "Manager removed.",
                () -> managers.remove(resourceId, userId));
    }

    // ---- helpers --------------------------------------------------------------------------------

    /** Adds the resource, its organization and the caller's rights; denies callers who may not see it. */
    private ResourceResponse loadHeader(UUID resourceId, Model model) {
        ResourceResponse resource = resources.get(resourceId);
        OrganizationResponse organization = organizations.get(resource.organizationId());
        model.addAttribute("resource", resource);
        model.addAttribute("organization", organization);
        model.addAttribute("canManage", resource.canManage());
        model.addAttribute("isAdmin", organization.myRole() == Role.ADMIN);
        return resource;
    }

    private void prepareCreate(UUID organizationId, Model model) {
        OrganizationResponse organization = organizations.get(organizationId);
        if (organization.myRole() != Role.ADMIN) {
            throw new AccessDeniedException("Only administrators can create resources.");
        }
        model.addAttribute("organization", organization);
        model.addAttribute("editing", false);
        model.addAttribute("zones", ZONES);
        model.addAttribute("categories", resources.categories(organizationId));
    }

    private ResourceResponse prepareEdit(UUID resourceId, Model model) {
        ResourceResponse resource = loadHeader(resourceId, model);
        if (!resource.canManage()) {
            throw new AccessDeniedException("You do not manage this resource.");
        }
        model.addAttribute("editing", true);
        model.addAttribute("zones", ZONES);
        model.addAttribute("categories", resources.categories(resource.organizationId()));
        return resource;
    }

    private static String act(String target, RedirectAttributes redirect, String success, Runnable action) {
        try {
            action.run();
            redirect.addFlashAttribute("success", success);
        } catch (ApplicationException ex) {
            redirect.addFlashAttribute("error", ex.getMessage());
        }
        return target;
    }
}
