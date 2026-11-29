package com.slotwise.web;

import java.time.LocalDate;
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
import com.slotwise.reservation.ReservationPolicyService;
import com.slotwise.reservation.ReservationQuery;
import com.slotwise.reservation.ReservationService;
import com.slotwise.reservation.ReservationView;
import com.slotwise.reservation.dto.BookReservationRequest;
import com.slotwise.reservation.dto.BookingResult;
import com.slotwise.reservation.dto.ReservationResponse;
import com.slotwise.resource.AvailabilityService;
import com.slotwise.resource.ResourceService;
import com.slotwise.resource.dto.ResourceResponse;
import com.slotwise.web.ReservationForms.BookingForm;

import jakarta.validation.Valid;

/**
 * Booking pages. A thin layer over {@link ReservationService}: everything that matters (ownership, tenant,
 * policy, conflicts) is decided there; this class only converts form input and shows the outcome.
 */
@Controller
class ReservationPageController {

    private static final int PAGE_SIZE = 10;

    private final ReservationService reservations;
    private final ReservationPolicyService policies;
    private final ResourceService resources;
    private final OrganizationService organizations;
    private final AvailabilityService availability;
    private final ResourceNotices notices;

    ReservationPageController(ReservationService reservations, ReservationPolicyService policies,
            ResourceService resources, OrganizationService organizations, AvailabilityService availability,
            ResourceNotices notices) {
        this.notices = notices;
        this.reservations = reservations;
        this.policies = policies;
        this.resources = resources;
        this.organizations = organizations;
        this.availability = availability;
    }

    @GetMapping("/resources/{resourceId}/book")
    String bookForm(@PathVariable UUID resourceId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            Model model) {
        prepare(resourceId, date, model);
        if (!model.containsAttribute("form")) {
            BookingForm form = new BookingForm();
            form.setDate(((com.slotwise.resource.dto.AvailabilityResponse) model.getAttribute("availability")).date());
            model.addAttribute("form", form);
        }
        return "reservation-book";
    }

    @PostMapping("/resources/{resourceId}/book")
    String book(@PathVariable UUID resourceId, @Valid @ModelAttribute("form") BookingForm form, BindingResult errors,
            Model model, RedirectAttributes redirect) {
        if (!errors.hasErrors()) {
            try {
                BookingResult result = reservations.book(
                        new BookReservationRequest(resourceId, form.startText(), form.endText()), form.getIdempotencyKey());
                redirect.addFlashAttribute("success", notices.bookedMessage(
                        notices.isSimulatedResource(resourceId), result.replayed()));
                return "redirect:/reservations/" + result.reservation().id();
            } catch (ApplicationException ex) {
                model.addAttribute("error", ex.getMessage());
            }
        }
        prepare(resourceId, form.getDate(), model);
        return "reservation-book";
    }

    @GetMapping("/reservations")
    String mine(@RequestParam(required = false) ReservationView view, @RequestParam(defaultValue = "0") int page,
            Model model) {
        ReservationView shown = view == null ? ReservationView.UPCOMING : view;
        var result = reservations.listMine(new ReservationQuery(shown, null, null, null), page, PAGE_SIZE);
        model.addAttribute("result", result);
        model.addAttribute("view", shown);
        model.addAttribute("views", ReservationView.values());
        model.addAttribute("simulated", notices.among(result.content().stream().map(ReservationResponse::resourceId).toList()));
        return "reservations";
    }

    @GetMapping("/reservations/{reservationId}")
    String detail(@PathVariable UUID reservationId, @RequestParam(required = false) String booked, Model model) {
        ReservationResponse reservation = reservations.get(reservationId);
        if ("1".equals(booked) && !model.containsAttribute("success")) {
            model.addAttribute("success", notices.bookedMessage(notices.isSimulatedResource(reservation.resourceId()), false));
        }
        model.addAttribute("reservation", reservation);
        model.addAttribute("resourceCategory", categoryOf(reservation));
        return "reservation";
    }

    @PostMapping("/reservations/{reservationId}/cancel")
    String cancel(@PathVariable UUID reservationId, @RequestParam(required = false) String reason,
            RedirectAttributes redirect) {
        try {
            ReservationResponse cancelled = reservations.cancel(reservationId, reason);
            redirect.addFlashAttribute("success", notices.cancelledMessage(notices.isSimulatedResource(cancelled.resourceId())));
        } catch (ApplicationException ex) {
            redirect.addFlashAttribute("error", ex.getMessage());
        }
        return "redirect:/reservations/" + reservationId;
    }

    @GetMapping("/resources/{resourceId}/reservations")
    String forResource(@PathVariable UUID resourceId, @RequestParam(required = false) ReservationView view,
            @RequestParam(defaultValue = "0") int page, Model model) {
        header(resourceId, model);
        ReservationView shown = view == null ? ReservationView.UPCOMING : view;
        model.addAttribute("result", reservations.listForResource(resourceId,
                new ReservationQuery(shown, null, null, null), page, PAGE_SIZE));
        model.addAttribute("view", shown);
        model.addAttribute("views", ReservationView.values());
        return "resource-reservations";
    }

    private void prepare(UUID resourceId, LocalDate date, Model model) {
        header(resourceId, model);
        model.addAttribute("availability", availability.availability(resourceId, date));
        model.addAttribute("policy", policies.get(resourceId));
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

    /** The resource's category, only used to show an honest notice (for example "simulated request"); empty when it cannot be read. */
    private String categoryOf(ReservationResponse reservation) {
        try {
            return resources.get(reservation.resourceId()).category();
        } catch (RuntimeException unreadable) { // a soft-deleted resource, or no longer a member: the page must still render
            return "";
        }
    }
}
