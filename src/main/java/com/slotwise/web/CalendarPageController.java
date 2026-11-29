package com.slotwise.web;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.UUID;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

import com.slotwise.organization.OrganizationService;
import com.slotwise.organization.Role;
import com.slotwise.organization.dto.OrganizationResponse;
import com.slotwise.resource.ResourceService;
import com.slotwise.resource.dto.ResourceResponse;

/**
 * The booking calendar page. It only renders the shell: the data comes from {@code GET /api/v1/resources/{id}/calendar}
 * and bookings go to {@code POST /api/v1/reservations}, so authorization, availability and conflict handling stay in
 * the services that already own them. An unparseable {@code date} is ignored (the calendar opens on today).
 */
@Controller
class CalendarPageController {

    /** Strict: the default resolver would quietly turn 2030-02-31 into 2030-02-28. */
    private static final java.time.format.DateTimeFormatter STRICT_DATE = java.time.format.DateTimeFormatter
            .ofPattern("uuuu-MM-dd").withResolverStyle(java.time.format.ResolverStyle.STRICT);

    private final ResourceService resources;
    private final OrganizationService organizations;

    CalendarPageController(ResourceService resources, OrganizationService organizations) {
        this.resources = resources;
        this.organizations = organizations;
    }

    @GetMapping("/resources/{resourceId}/calendar")
    String calendar(@PathVariable UUID resourceId, @RequestParam(required = false) String date, Model model) {
        ResourceResponse resource = resources.get(resourceId);
        OrganizationResponse organization = organizations.get(resource.organizationId());
        model.addAttribute("resource", resource);
        model.addAttribute("organization", organization);
        model.addAttribute("simulated", com.slotwise.common.SimulatedFacility.isSimulated(resource.category()));
        model.addAttribute("canManage", resource.canManage());
        model.addAttribute("isAdmin", organization.myRole() == Role.ADMIN);
        model.addAttribute("initialDate", lenient(date));
        return "resource-calendar";
    }

    private static String lenient(String text) {
        if (text == null || text.length() != 10) {
            return "";
        }
        try {
            return LocalDate.parse(text, STRICT_DATE).toString();
        } catch (DateTimeParseException ex) {
            return "";
        }
    }
}
