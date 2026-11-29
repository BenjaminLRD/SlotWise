package com.slotwise.resource;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;

import com.slotwise.organization.MembershipStatus;
import com.slotwise.organization.OrganizationMember;
import com.slotwise.organization.Role;
import com.slotwise.support.ApiIntegrationTest;

/**
 * Fixtures for resource tests. Data is set up directly through repositories; the behaviour under test goes
 * through the real HTTP stack in the subclasses.
 */
public abstract class ResourceIntegrationTest extends ApiIntegrationTest {

    @Autowired
    protected ResourceRepository resourceRepository;
    @Autowired
    protected ManagerAssignmentRepository assignmentRepository;
    @Autowired
    protected ScheduleRepository scheduleRepository;
    @Autowired
    protected MaintenanceRepository maintenanceRepository;

    protected UUID createResource(UUID organizationId, String name) {
        return createResource(organizationId, name, "UTC");
    }

    protected UUID createResource(UUID organizationId, String name, String timeZone) {
        return resourceRepository.saveAndFlush(
                new Resource(organizationId, name, null, "Computer lab", "Building A", 20, timeZone)).getId();
    }

    protected void setStatus(UUID resourceId, ResourceStatus status) {
        Resource resource = resourceRepository.findById(resourceId).orElseThrow();
        resource.changeStatus(status);
        resourceRepository.saveAndFlush(resource);
    }

    protected void assign(UUID organizationId, UUID resourceId, UUID userId) {
        assignmentRepository.saveAndFlush(new ManagerAssignment(organizationId, resourceId, userId, null));
    }

    protected void setMembership(UUID organizationId, UUID userId, Role role, MembershipStatus status) {
        OrganizationMember member = memberRepository.findInOrganization(organizationId, userId).orElseThrow();
        member.changeRole(role);
        member.changeStatus(status);
        memberRepository.saveAndFlush(member);
    }

    protected void openDay(UUID resourceId, DayOfWeek day, String from, String to) {
        scheduleRepository.saveAndFlush(new ScheduleEntry(resourceId, day, LocalTime.parse(from), LocalTime.parse(to)));
    }

    protected UUID addMaintenance(UUID resourceId, String startIso, String endIso, String reason) {
        return maintenanceRepository.saveAndFlush(new MaintenancePeriod(resourceId, Instant.parse(startIso),
                Instant.parse(endIso), reason, null)).getId();
    }

    // ---- JSON helpers ---------------------------------------------------------------------------

    protected static String createBody(String name, String category, int capacity, String zone) {
        return "{\"name\":\"" + name + "\",\"category\":\"" + category + "\",\"capacity\":" + capacity
                + ",\"timeZone\":\"" + zone + "\",\"location\":\"Room 1\",\"description\":\"A room\"}";
    }

    /** An open day: {@code intervals} look like {@code "09:00-12:00"}. */
    protected static String openDayJson(String day, String... intervals) {
        StringBuilder out = new StringBuilder("{\"dayOfWeek\":\"" + day + "\",\"closed\":false,\"intervals\":[");
        for (int i = 0; i < intervals.length; i++) {
            String[] parts = intervals[i].split("-");
            out.append(i > 0 ? "," : "").append("{\"opensAt\":\"").append(parts[0]).append("\",\"closesAt\":\"")
                    .append(parts[1]).append("\"}");
        }
        return out.append("]}").toString();
    }

    protected static String closedDayJson(String day) {
        return "{\"dayOfWeek\":\"" + day + "\",\"closed\":true,\"intervals\":[]}";
    }

    protected static String weekJson(String... days) {
        return "{\"days\":[" + String.join(",", days) + "]}";
    }
}
