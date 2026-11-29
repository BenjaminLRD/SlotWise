package com.slotwise.web;

import java.util.UUID;
import java.util.function.Function;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;

import com.slotwise.analytics.AnalyticsQuery;
import com.slotwise.analytics.AnalyticsService;
import com.slotwise.analytics.ReportPeriod;
import com.slotwise.analytics.dto.AnalyticsDtos.Dashboard;
import com.slotwise.common.exception.ApplicationException;
import com.slotwise.organization.OrganizationService;
import com.slotwise.organization.Role;
import com.slotwise.organization.dto.OrganizationResponse;
import com.slotwise.resource.ResourceService;
import com.slotwise.resource.dto.ResourceResponse;

import org.springframework.http.HttpStatus;

/**
 * Analytics dashboards: a thin layer over {@link AnalyticsService}. Scope and authorization are decided there; the
 * page only renders what it returns. An invalid filter (a custom range that is too long, an unknown zone) is shown
 * as a message above the default report instead of an error page.
 */
@Controller
class AnalyticsPageController {

    private static final AnalyticsQuery DEFAULT = new AnalyticsQuery(ReportPeriod.LAST_30_DAYS, null, null, null, null, null);

    private final AnalyticsService analytics;
    private final OrganizationService organizations;
    private final ResourceService resources;

    AnalyticsPageController(AnalyticsService analytics, OrganizationService organizations, ResourceService resources) {
        this.analytics = analytics;
        this.organizations = organizations;
        this.resources = resources;
    }

    @GetMapping("/organizations/{organizationId}/analytics")
    String organization(@PathVariable UUID organizationId, @ModelAttribute("q") AnalyticsQuery query,
            BindingResult binding, Model model) {
        OrganizationResponse organization = organizations.get(organizationId);
        model.addAttribute("csvBase", "/api/v1/organizations/" + organizationId + "/analytics");
        show(model, query, binding, q -> analytics.orgDashboard(organizationId, q));
        model.addAttribute("organization", organization);
        model.addAttribute("title", organization.name() + ": analytics");
        model.addAttribute("baseUrl", "/organizations/" + organizationId + "/analytics");
        model.addAttribute("backUrl", "/organizations/" + organizationId);
        model.addAttribute("kind", "ORGANIZATION");
        return "analytics";
    }

    @GetMapping("/organizations/{organizationId}/analytics/managed")
    String managed(@PathVariable UUID organizationId, @ModelAttribute("q") AnalyticsQuery query,
            BindingResult binding, Model model) {
        OrganizationResponse organization = organizations.get(organizationId);
        show(model, query, binding, q -> analytics.managedDashboard(organizationId, q));
        model.addAttribute("organization", organization);
        model.addAttribute("title", "Analytics of the resources you manage");
        model.addAttribute("baseUrl", "/organizations/" + organizationId + "/analytics/managed");
        model.addAttribute("backUrl", "/organizations/" + organizationId);
        model.addAttribute("kind", organization.myRole() == Role.ADMIN ? "ORGANIZATION" : "MANAGED");
        return "analytics";
    }

    @GetMapping("/resources/{resourceId}/analytics")
    String resource(@PathVariable UUID resourceId, @ModelAttribute("q") AnalyticsQuery query, BindingResult binding,
            Model model) {
        ResourceResponse resource = resources.get(resourceId);
        model.addAttribute("csvBase", "/api/v1/resources/" + resourceId + "/analytics");
        show(model, query, binding, q -> analytics.resourceDashboard(resourceId, q));
        OrganizationResponse organization = organizations.get(resource.organizationId());
        model.addAttribute("resource", resource);
        model.addAttribute("organization", organization);
        model.addAttribute("canManage", resource.canManage());
        model.addAttribute("isAdmin", organization.myRole() == Role.ADMIN);
        model.addAttribute("title", resource.name() + ": analytics");
        model.addAttribute("baseUrl", "/resources/" + resourceId + "/analytics");
        model.addAttribute("backUrl", "/resources/" + resourceId);
        model.addAttribute("kind", "RESOURCE");
        return "analytics";
    }

    private void show(Model model, AnalyticsQuery query, BindingResult binding, Function<AnalyticsQuery, Dashboard> loader) {
        AnalyticsQuery effective = binding.hasErrors() ? DEFAULT : query;
        if (binding.hasErrors()) {
            model.addAttribute("error", "Some filters were not understood (check the dates, period and resource).");
        }
        try {
            model.addAttribute("d", loader.apply(effective));
        } catch (ApplicationException ex) {
            if (ex.status() != HttpStatus.BAD_REQUEST) {
                throw ex;
            }
            model.addAttribute("error", ex.getMessage());
            model.addAttribute("d", loader.apply(DEFAULT));
            effective = DEFAULT;
        }
        Dashboard shown = (Dashboard) model.getAttribute("d");
        model.addAttribute("trendMax", shown.overview().dailyTrend().stream()
                .mapToLong(p -> p.confirmed() + p.cancelled()).max().orElse(0));
        model.addAttribute("hourMax", shown.reservations().byHour().stream().mapToLong(b -> b.count()).max().orElse(0));
        model.addAttribute("dowMax", shown.reservations().byDayOfWeek().stream().mapToLong(b -> b.count()).max().orElse(0));
        model.addAttribute("q", effective);
        String csvBase = (String) model.getAttribute("csvBase");
        if (csvBase != null) { // exports follow exactly the dates shown, and the resource filter if one is set
            var period = shown.overview().period();
            String filter = "?period=CUSTOM&from=" + period.from() + "&to=" + period.to()
                    + (effective.resourceId() != null ? "&resourceId=" + effective.resourceId() : "");
            model.addAttribute("csvReservations", csvBase + "/reservations.csv" + filter);
            model.addAttribute("csvUtilization", csvBase + "/utilization.csv" + filter);
        }
        model.addAttribute("periods", ReportPeriod.values());
    }
}
