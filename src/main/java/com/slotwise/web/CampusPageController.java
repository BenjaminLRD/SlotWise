package com.slotwise.web;

import java.util.UUID;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

import com.slotwise.campus.CampusService;
import com.slotwise.common.exception.NotFoundException;

/**
 * Campus discovery pages: the facilities overview with the library floors, and the interactive map. They only read
 * resource data through {@link CampusService}; booking itself stays on the existing resource and calendar pages.
 */
@Controller
class CampusPageController {

    private final CampusService campus;

    CampusPageController(CampusService campus) {
        this.campus = campus;
    }

    @GetMapping("/organizations/{organizationId}/campus")
    String overview(@PathVariable UUID organizationId, @RequestParam(required = false) String floor, Model model) {
        CampusService.Overview overview = campus.overview(organizationId);
        model.addAttribute("organization", overview.organization());
        model.addAttribute("overview", overview);
        model.addAttribute("hasMap", overview.map().isPresent());
        model.addAttribute("library", campus.library(organizationId, floor));
        return "campus";
    }

    @GetMapping("/organizations/{organizationId}/campus-map")
    String map(@PathVariable UUID organizationId, Model model) {
        CampusService.MapView view = campus.map(organizationId)
                .orElseThrow(() -> new NotFoundException("This organization has no campus map."));
        model.addAttribute("organization", view.organization());
        model.addAttribute("view", view);
        return "campus-map";
    }
}
