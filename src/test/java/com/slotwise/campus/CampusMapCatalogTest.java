package com.slotwise.campus;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.slotwise.campus.CampusMapCatalog.CampusMap;

/** The hotspot data is a coordinate system relative to the original image, never viewport pixels. */
class CampusMapCatalogTest {

    private final CampusMap map = CampusMapCatalog.forOrganization(ThaparDemoSeeder.SLUG).orElseThrow();

    @Test
    void everyHotspotLiesInsideTheOriginalImageAndIdsAreUnique() {
        assertThat(map.width()).isEqualTo(1200);
        assertThat(map.height()).isEqualTo(652);
        Set<String> ids = new HashSet<>();
        map.hotspots().forEach(h -> {
            assertThat(h.x()).as(h.id()).isBetween(0, map.width());
            assertThat(h.y()).as(h.id()).isBetween(0, map.height());
            assertThat(ids.add(h.id())).as("unique id " + h.id()).isTrue();
            assertThat(h.buildings()).as(h.id()).isNotEmpty();
            assertThat(h.label()).isNotBlank();
        });
    }

    @Test
    void onlyBookableBuildingsAreOnTheMapAndTheOthersAreDeliberatelyAbsent() {
        Set<String> ids = new HashSet<>();
        map.hotspots().forEach(h -> ids.add(h.id()));
        assertThat(ids).hasSize(21);
        // the ELC and its workshops have no identifiable place on the supplied map, so they have no hotspot
        assertThat(ids).noneMatch(id -> id.contains("elc"));
    }

    @Test
    void theSixteenHostelsAreMarkersMeasuredFromTheMarkedMapEachLinkedToItsGuestRoomBuilding() {
        String[] ids = { "hostel-i", "hostel-n", "hostel-k", "hostel-l", "hostel-m", "hostel-d", "hostel-c", "hostel-b", "hostel-o", "hostel-j",
                "hostel-e", "hostel-g", "hostel-f", "hostel-fra", "hostel-frg", "hostel-h" };
        var hostels = map.hotspots().stream().filter(h -> h.id().startsWith("hostel-")).toList();
        assertThat(hostels.stream().map(h -> h.id())).containsExactlyInAnyOrder(ids);
        assertThat(map.hotspots()).as("5 other places + 16 hostels").hasSize(21);
        // every hostel hotspot lists exactly the building of the two seeded guest rooms
        var buildings = HostelGuestRooms.HOSTELS.stream().map(h -> h.building()).toList();
        assertThat(hostels.stream().flatMap(h -> h.buildings().stream())).containsExactlyInAnyOrderElementsOf(buildings);
        // centres of the red markings on the supplied 1246 x 676 map, scaled to the 1200 x 652 asset (tolerance 6 px); I and N are the original markers
        String[] marked = { "hostel-k", "hostel-l", "hostel-m", "hostel-d", "hostel-c", "hostel-b", "hostel-o", "hostel-j", "hostel-e", "hostel-g",
                "hostel-f", "hostel-fra", "hostel-frg", "hostel-h" };
        int[][] centres = { { 465, 77 }, { 694, 74 }, { 209, 478 }, { 110, 584 }, { 197, 571 }, { 379, 572 }, { 298, 588 }, { 389, 484 },
                { 685, 292 }, { 691, 371 }, { 679, 601 }, { 128, 370 }, { 124, 300 }, { 477, 490 } };
        for (int i = 0; i < marked.length; i++) {
            String id = marked[i];
            var h = hostels.stream().filter(x -> x.id().equals(id)).findFirst().orElseThrow();
            assertThat(h.x()).as(id + " x").isCloseTo((int) Math.round(centres[i][0] * 1200.0 / 1246), org.assertj.core.data.Offset.offset(6));
            assertThat(h.y()).as(id + " y").isCloseTo((int) Math.round(centres[i][1] * 652.0 / 676), org.assertj.core.data.Offset.offset(6));
            assertThat(h.summary()).contains("Two illustrative guest rooms").contains("Simulated request");
        }
        // the original markers did not move
        var i = hostels.stream().filter(x -> x.id().equals("hostel-i")).findFirst().orElseThrow();
        var n = hostels.stream().filter(x -> x.id().equals("hostel-n")).findFirst().orElseThrow();
        assertThat(new int[] { i.x(), i.y(), n.x(), n.y() }).containsExactly(748, 296, 746, 352);
        // no two markers sit on top of each other
        var all = map.hotspots();
        for (int a = 0; a < all.size(); a++) {
            for (int b = a + 1; b < all.size(); b++) {
                double d = Math.hypot(all.get(a).x() - all.get(b).x(), all.get(a).y() - all.get(b).y());
                assertThat(d).as(all.get(a).id() + " / " + all.get(b).id()).isGreaterThan(30);
            }
        }
    }

    @Test
    void otherOrganizationsHaveNoMapAndLocationsSplitIntoBuildingAndDetail() {
        assertThat(CampusMapCatalog.forOrganization("demo-university")).isEmpty();
        assertThat(CampusMapCatalog.buildingOf("Nava Nalanda Central Library · Second floor")).isEqualTo("Nava Nalanda Central Library");
        assertThat(CampusMapCatalog.buildingOf("Building A")).isEqualTo("Building A");
        assertThat(CampusMapCatalog.buildingOf(null)).isEmpty();
    }

    @Test
    void theImageAssetExistsAtThePathThePageUses() {
        assertThat(getClass().getResource("/static" + map.image())).as("map image on the classpath").isNotNull();
    }
}
