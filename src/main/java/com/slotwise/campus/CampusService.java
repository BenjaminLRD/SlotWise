package com.slotwise.campus;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.slotwise.campus.CampusMapCatalog.CampusMap;
import com.slotwise.campus.CampusMapCatalog.Hotspot;
import com.slotwise.organization.OrganizationService;
import com.slotwise.organization.dto.OrganizationResponse;
import com.slotwise.resource.Resource;
import com.slotwise.resource.ResourceRepository;
import com.slotwise.resource.ResourceStatus;

/**
 * Read-only discovery over an organization's resources: the campus overview, the map and the library floors. It
 * reuses the resource data and exposes nothing about reservations or people. Every method re-checks that the caller is an
 * active member of the organization (the same oracle as the other organization pages); soft-deleted resources are never
 * returned.
 */
@Service
public class CampusService {

    /** The library building name used in resource locations, and the category of an individual study seat. */
    public static final String LIBRARY = "Nava Nalanda Central Library";
    public static final String SEAT_CATEGORY = "Library seat";
    /** The user-facing seating floors, lowest first (the fourth floor holds the server room and stacks: no seating). */
    static final List<String> FLOOR_ORDER = List.of("Ground floor", "First floor", "Second floor", "Third floor");

    /** A bookable resource as the campus pages show it. */
    public record CampusResource(UUID id, String name, String category, String building, String detail, int capacity,
            ResourceStatus status, String description) {
    }

    /** A hotspot that holds at least one bookable resource. */
    public record HotspotView(Hotspot hotspot, double leftPercent, double topPercent, List<CampusResource> resources) {
    }

    public record CategoryCount(String category, int count) {
    }

    public record Overview(OrganizationResponse organization, Optional<CampusMap> map, List<CategoryCount> categories,
            int resourceCount) {
    }

    public record MapView(OrganizationResponse organization, CampusMap map, List<HotspotView> hotspots) {
    }

    /** The library page: a floor selector, the seats of the chosen floor and the rooms. */
    public record LibraryView(OrganizationResponse organization, List<String> floors, String selectedFloor,
            List<CampusResource> seats, List<CampusResource> rooms, int seatsOnAllFloors) {
    }

    private final OrganizationService organizations;
    private final ResourceRepository resources;

    CampusService(OrganizationService organizations, ResourceRepository resources) {
        this.organizations = organizations;
        this.resources = resources;
    }

    @PreAuthorize("@orgAccess.isMember(#organizationId)")
    @Transactional(readOnly = true)
    public Overview overview(UUID organizationId) {
        OrganizationResponse organization = organizations.get(organizationId);
        List<CampusResource> all = visible(organizationId);
        Map<String, Integer> counts = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        all.forEach(r -> counts.merge(r.category(), 1, Integer::sum));
        List<CategoryCount> categories = counts.entrySet().stream().map(e -> new CategoryCount(e.getKey(), e.getValue()))
                .toList();
        return new Overview(organization, CampusMapCatalog.forOrganization(organization.slug()), categories, all.size());
    }

    /** The map with only those hotspots that contain bookable resources; empty when the organization has no map. */
    @PreAuthorize("@orgAccess.isMember(#organizationId)")
    @Transactional(readOnly = true)
    public Optional<MapView> map(UUID organizationId) {
        OrganizationResponse organization = organizations.get(organizationId);
        Optional<CampusMap> catalog = CampusMapCatalog.forOrganization(organization.slug());
        if (catalog.isEmpty()) {
            return Optional.empty();
        }
        CampusMap map = catalog.get();
        Map<String, List<CampusResource>> byBuilding = new LinkedHashMap<>();
        visible(organizationId).forEach(r -> byBuilding.computeIfAbsent(r.building(), b -> new ArrayList<>()).add(r));
        List<HotspotView> hotspots = new ArrayList<>();
        for (Hotspot hotspot : map.hotspots()) {
            List<CampusResource> inside = new ArrayList<>();
            hotspot.buildings().forEach(b -> inside.addAll(byBuilding.getOrDefault(b, List.of())));
            if (!inside.isEmpty()) {
                // lowest floor first, then by type and name (the query orders by the location text, which puts "First" before "Ground")
                inside.sort(java.util.Comparator.comparingInt((CampusResource r) -> floorRank(r.detail()))
                        .thenComparing(CampusResource::category, String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(CampusResource::name));
                hotspots.add(new HotspotView(hotspot, 100.0 * hotspot.x() / map.width(),
                        100.0 * hotspot.y() / map.height(), List.copyOf(inside)));
            }
        }
        return Optional.of(new MapView(organization, map, List.copyOf(hotspots)));
    }

    @PreAuthorize("@orgAccess.isMember(#organizationId)")
    @Transactional(readOnly = true)
    public LibraryView library(UUID organizationId, String floor) {
        OrganizationResponse organization = organizations.get(organizationId);
        List<CampusResource> inLibrary = visible(organizationId).stream().filter(r -> LIBRARY.equals(r.building())).toList();
        List<CampusResource> seats = inLibrary.stream().filter(r -> SEAT_CATEGORY.equalsIgnoreCase(r.category())).toList();
        List<String> floors = seats.stream().map(CampusResource::detail).distinct()
                .sorted(java.util.Comparator.comparingInt((String f) -> {
                    int rank = FLOOR_ORDER.indexOf(f);
                    return rank < 0 ? FLOOR_ORDER.size() : rank;
                }).thenComparing(java.util.Comparator.naturalOrder())).toList();
        String selected = floor != null && floors.contains(floor) ? floor : (floors.isEmpty() ? "" : floors.get(0));
        List<CampusResource> onFloor = seats.stream().filter(r -> r.detail().equals(selected)).toList();
        List<CampusResource> rooms = inLibrary.stream().filter(r -> !SEAT_CATEGORY.equalsIgnoreCase(r.category())).toList();
        return new LibraryView(organization, floors, selected, onFloor, rooms, seats.size());
    }

    private static int floorRank(String detail) {
        int rank = FLOOR_ORDER.indexOf(detail);
        return rank < 0 ? FLOOR_ORDER.size() : rank;
    }

    private List<CampusResource> visible(UUID organizationId) {
        return resources.findByOrganizationIdAndStatusNotOrderByLocationAscNameAsc(organizationId, ResourceStatus.INACTIVE)
                .stream().map(CampusService::toView).toList();
    }

    private static CampusResource toView(Resource r) {
        String location = r.getLocation() == null ? "" : r.getLocation();
        int at = location.indexOf(CampusMapCatalog.BUILDING_SEPARATOR);
        String detail = at < 0 ? "" : location.substring(at + CampusMapCatalog.BUILDING_SEPARATOR.length()).strip();
        return new CampusResource(r.getId(), r.getName(), r.getCategory(), CampusMapCatalog.buildingOf(location), detail,
                r.getCapacity(), r.getStatus(), r.getDescription());
    }
}
