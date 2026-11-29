package com.slotwise.campus;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The interactive campus maps: which image, and which places on it contain bookable resources.
 *
 * <p>Coordinates are pixels of the ORIGINAL image ({@code width} x {@code height}); the page turns them into
 * percentages, so the markers stay on their buildings at any display size. A hotspot lists the building names
 * ({@link #BUILDING_SEPARATOR the part of a resource's location before the separator}) it stands for; it is only shown
 * when at least one visible resource in the organization has such a location. Landmarks that hold no bookable
 * resource are deliberately absent.
 */
public final class CampusMapCatalog {

    /** A resource's {@code location} is "Building{@value} detail", e.g. "Nava Nalanda Central Library · Floor 2". */
    public static final String BUILDING_SEPARATOR = " · ";

    /** A place on the map; it is shown when at least one visible resource has a location in one of its {@code buildings}. */
    public record Hotspot(String id, String label, int x, int y, List<String> buildings, String summary) {
    }

    public record CampusMap(String organizationSlug, String image, int width, int height, String alt,
            String attribution, List<Hotspot> hotspots) {
    }

    private static final String GUEST_ROOMS = " Two illustrative guest rooms (demo inventory: the institute does not publish room counts)."
            + " Simulated request: real allotment needs the hostel authority's approval.";

    /** A hostel: its guest rooms are the resources whose location starts with {@code building}. */
    private static Hotspot hostel(String id, String label, int x, int y, String building, String mapNote) {
        return new Hotspot(id, label, x, y, List.of(building), mapNote + GUEST_ROOMS);
    }

    // Positions read from the supplied FROSH 2024 campus map (1200 x 652 px). The hostel markers (hostel(...) below)
    // were measured from the owner's marked copy of that map (1246 x 676 px, the same drawing at a slightly larger size): the
    // centre of each red marking, scaled by 1200/1246 and 652/676.
    private static final CampusMap THAPAR = new CampusMap("tiet-patiala", "/images/campus/thapar-campus-map.webp",
            1200, 652,
            "Illustrated map of the Thapar Institute campus in Patiala with its gates, hostels, sports grounds, "
                    + "academic blocks and the library",
            "Campus map: FROSH 2024 (supplied by the project owner). Used as the geographic base; markers are added by SlotWise.",
            List.of(
                    new Hotspot("library", "Nava Nalanda Central Library", 886, 366,
                            List.of("Nava Nalanda Central Library"),
                            "Illustrative study seats on the ground to third floors (the building has five storeys), Group Discussion Rooms, the Seminar Hall and the Presentation Practice Room."),
                    new Hotspot("lt", "Lecture Theatres (LT)", 836, 323, List.of("Lecture Theatres (LT)"),
                            "Lecture theatre LT101 in the Learning Centre (capacity is a demo value)."),
                    new Hotspot("lp-101", "LP 101-103", 829, 372, List.of("LP 101-103"),
                            "Lecture rooms LP-101, LP-102 and LP-103 (capacities are demo values)."),
                    new Hotspot("lp-110", "LP 110-111", 905, 274, List.of("LP 110-111"),
                            "Lecture rooms LP-110 and LP-111, known only from the supplied map (capacities are demo values)."),
                    new Hotspot("csed", "CS Block (CSED)", 843, 268, List.of("CS Block (CSED)"),
                            "Five Programming Labs of the Computer Science and Engineering Department (one of 33 labs listed publicly; the others are not bookable here)."),
                    hostel("hostel-i", "Hostel I: Ira Hall", 748, 296, "Ira Hall (Hostel I)", "Guest rooms."),
                    hostel("hostel-n", "Hostel N: Ananta Hall", 746, 352, "Ananta Hall (Hostel N)", "Guest rooms."),
                    hostel("hostel-k", "Hostel K: Ambaram Hall", 448, 74, "Ambaram Hall (Hostel K)", "Marked on the supplied map."),
                    hostel("hostel-l", "Hostel L: Viyat Hall", 668, 72, "Viyat Hall (Hostel L)", "Marked on the supplied map."),
                    hostel("hostel-e", "Hostel E", 660, 282, "Hostel E", "Marked on the supplied map; the map prints \"Vasudha Hall\" beside this block."),
                    hostel("hostel-g", "Hostel G", 665, 358, "Hostel G", "Marked on the supplied map; the map prints \"Vasudha Hall\" beside this block."),
                    hostel("hostel-m", "Hostel M: Anantam Hall", 201, 461, "Anantam Hall (Hostel M)", "Marked on the supplied map."),
                    hostel("hostel-j", "Hostel J: Tejas Hall", 375, 467, "Tejas Hall (Hostel J)", "Marked on the supplied map."),
                    hostel("hostel-h", "Hostel H: Vyan Hall", 460, 473, "Vyan Hall (Hostel H)", "Marked on the supplied map."),
                    hostel("hostel-d", "Hostel D: Neeram Hall", 106, 564, "Neeram Hall (Hostel D)", "Marked on the supplied map."),
                    hostel("hostel-c", "Hostel C: Prithvi Hall", 190, 551, "Prithvi Hall (Hostel C)", "Marked on the supplied map."),
                    hostel("hostel-o", "Hostel O: Vyom Hall", 287, 568, "Vyom Hall (Hostel O)", "Marked on the supplied map."),
                    hostel("hostel-b", "Hostel B: Amritam Hall", 365, 552, "Amritam Hall (Hostel B)", "Marked on the supplied map."),
                    hostel("hostel-f", "Hostel F", 654, 580, "Hostel F", "Marked on the supplied map; the hall name printed under this building is partly covered by the marking."),
                    hostel("hostel-fra", "Hostel FRA", 123, 357, "Hostel FRA", "Marked on the supplied map in the FR block."),
                    hostel("hostel-frg", "Hostel FRG", 120, 289, "Hostel FRG", "Marked on the supplied map in the FR block.")));

    private static final Map<String, CampusMap> BY_SLUG = Map.of(THAPAR.organizationSlug(), THAPAR);

    private CampusMapCatalog() {
    }

    /** The map of the organization with this slug, if it has one. */
    public static Optional<CampusMap> forOrganization(String slug) {
        return Optional.ofNullable(BY_SLUG.get(slug));
    }

    /** The building part of a resource location ("Nava Nalanda Central Library · Floor 2" gives the library). */
    public static String buildingOf(String location) {
        if (location == null) {
            return "";
        }
        int at = location.indexOf(BUILDING_SEPARATOR);
        return (at < 0 ? location : location.substring(0, at)).strip();
    }
}
