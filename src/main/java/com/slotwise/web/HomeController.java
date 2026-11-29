package com.slotwise.web;

import java.util.List;

import org.springframework.boot.info.BuildProperties;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

/** Serves the public landing page. */
@Controller
class HomeController {

    /** A functional area of the platform and its delivery state, shown on the landing page. */
    record ModuleSummary(String name, String description, String status) {
    }

    private static final List<ModuleSummary> MODULES = List.of(
            new ModuleSummary("Identity", "Registration, sign-in, profiles and organization membership with per-organization roles.", "Live"),
            new ModuleSummary("Organization", "Tenants, members and administrators, strictly isolated from each other.", "Live"),
            new ModuleSummary("Resource", "Rooms, labs and equipment with weekly schedules, maintenance windows and time zones.", "Live"),
            new ModuleSummary("Reservation", "Conflict-free, idempotent bookings backed by PostgreSQL exclusion constraints.", "Live"),
            new ModuleSummary("Waitlist", "FIFO queues that offer a freed slot to the next person, with timed acceptance.", "Live"),
            new ModuleSummary("Notification", "An in-application inbox for offers, expiries and queue changes.", "Live"),
            new ModuleSummary("Analytics", "Utilization, cancellations, waitlist conversion and maintenance impact, with CSV export.", "Live"));

    private final ObjectProvider<BuildProperties> buildProperties;

    HomeController(ObjectProvider<BuildProperties> buildProperties) {
        this.buildProperties = buildProperties;
    }

    @GetMapping("/")
    String index(Model model) {
        model.addAttribute("modules", MODULES);
        model.addAttribute("version", buildProperties.stream().findFirst().map(BuildProperties::getVersion).orElse("dev"));
        return "index";
    }
}
