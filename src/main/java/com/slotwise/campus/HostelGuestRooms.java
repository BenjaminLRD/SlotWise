package com.slotwise.campus;

import java.util.ArrayList;
import java.util.List;

/**
 * The illustrative guest-room inventory of the Thapar demonstration: exactly two rooms in each of the sixteen hostels that
 * are marked on the campus map. TIET does not publish guest-room counts; two per hostel is a deliberate demonstration
 * configuration, and every room carries the "simulated request" notice (see {@link ResourceNotices}). One definition serves
 * the seeder (new environments) and {@link HostelRoomProvisioner} (an existing database), so both produce identical rooms.
 *
 * <p>Hostels I and N predate the other fourteen: their rooms keep their original names ("Ira Hall Guest Room 1 (illustrative)").
 */
final class HostelGuestRooms {

    static final int ROOMS_PER_HOSTEL = 2;

    /** Same text on every room: what is simulated and the one-calendar-day limit of the booking engine. */
    static final String DESCRIPTION = "Illustrative guest room. TIET does not publish how many guest rooms each hostel has. SIMULATED REQUEST: "
            + "real allotment is subject to approval and meant mainly for medical or emergency needs. Demo limitation: "
            + "a booking here must fit inside one calendar day (4 to 23 hours); the booking engine cannot span midnight, "
            + "so overnight stays are not represented. Demonstration configuration.";

    /** {@code building} is the part of the location before the separator, which the map matches against. */
    record Hostel(String letter, String building, String namePrefix) {
    }

    record Room(Hostel hostel, int number, String name, String location, String description) {
    }

    /** The sixteen hostels, in map order: the two original ones first. */
    static final List<Hostel> HOSTELS = List.of(
            new Hostel("I", "Ira Hall (Hostel I)", "Ira Hall"),
            new Hostel("N", "Ananta Hall (Hostel N)", "Ananta Hall"),
            new Hostel("K", "Ambaram Hall (Hostel K)", "Hostel K"),
            new Hostel("L", "Viyat Hall (Hostel L)", "Hostel L"),
            new Hostel("M", "Anantam Hall (Hostel M)", "Hostel M"),
            new Hostel("J", "Tejas Hall (Hostel J)", "Hostel J"),
            new Hostel("H", "Vyan Hall (Hostel H)", "Hostel H"),
            new Hostel("D", "Neeram Hall (Hostel D)", "Hostel D"),
            new Hostel("C", "Prithvi Hall (Hostel C)", "Hostel C"),
            new Hostel("O", "Vyom Hall (Hostel O)", "Hostel O"),
            new Hostel("B", "Amritam Hall (Hostel B)", "Hostel B"),
            new Hostel("E", "Hostel E", "Hostel E"),
            new Hostel("G", "Hostel G", "Hostel G"),
            new Hostel("F", "Hostel F", "Hostel F"),
            new Hostel("FRA", "Hostel FRA", "Hostel FRA"),
            new Hostel("FRG", "Hostel FRG", "Hostel FRG"));

    private HostelGuestRooms() {
    }

    /** All 32 rooms. */
    static List<Room> all() {
        List<Room> rooms = new ArrayList<>();
        for (Hostel hostel : HOSTELS) {
            for (int i = 1; i <= ROOMS_PER_HOSTEL; i++) {
                rooms.add(new Room(hostel, i, hostel.namePrefix() + " Guest Room " + i + " (illustrative)",
                        hostel.building() + CampusMapCatalog.BUILDING_SEPARATOR + "Guest room " + i, DESCRIPTION));
            }
        }
        return rooms;
    }
}
