package com.slotwise.waitlist;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

/**
 * Maintenance next to the waitlist. A pending offer is a reservation in status OFFERED, so maintenance is refused over it
 * exactly as over a booking (nothing is ever cancelled behind a user's back), and a waiter whose time later turns out to be in
 * maintenance is closed as ineligible instead of being offered something that can no longer happen.
 */
class MaintenanceWaitlistInteractionIT extends WaitlistIntegrationTest {

    private ResultActions scheduleMaintenance(String start, String end) throws Exception {
        return postAs(admin, "/api/v1/resources/" + resourceId + "/maintenance", json("start", start, "end", end, "reason", "Floor works"));
    }

    private int maintenancePeriods() {
        return count("select count(*) from resource_maintenance where resource_id = ? and cancelled_at is null", resourceId);
    }

    @Test
    void maintenanceStaysRefusedWhileTheQueueKeepsPassingAHoldAlongAndIsAcceptedOnceItIsEmpty() throws Exception {
        UUID[] ids = occupiedByAliceWithBobAndCarolWaiting(at(5, "10:00"), at(5, "11:00"));

        scheduleMaintenance(at(5, "10:00"), at(5, "11:00")).andExpect(status().isConflict()).andExpect(jsonPath("$.conflictCount").value(1));

        cancelReservation(alice, ids[0]).andExpect(status().isOk());                 // the time frees up: Bob is offered a hold
        assertThat(entryStatus(ids[1])).isEqualTo("OFFERED");
        scheduleMaintenance(at(5, "10:00"), at(5, "11:00")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(containsString("held waitlist offers")));
        assertThat(entryStatus(ids[1])).as("the refused maintenance did not disturb the offer").isEqualTo("OFFERED");

        decline(bob, ids[1]).andExpect(status().isOk());                               // the next waiter, Carol, is offered the time
        assertThat(entryStatus(ids[2])).isEqualTo("OFFERED");
        scheduleMaintenance(at(5, "10:00"), at(5, "11:00")).andExpect(status().isConflict());

        decline(carol, ids[2]).andExpect(status().isOk());                             // nobody is left: the time is really free
        scheduleMaintenance(at(5, "10:00"), at(5, "11:00")).andExpect(status().isCreated());
        assertThat(maintenancePeriods()).isEqualTo(1);
        assertThat(overlappingBlockingPairs()).isZero();
        assertThat(count("""
                select count(*) from reservations r join resource_maintenance m on m.resource_id = r.resource_id and m.cancelled_at is null
                 where r.status in ('CONFIRMED', 'OFFERED') and tstzrange(r.starts_at, r.ends_at, '[)') && tstzrange(m.starts_at, m.ends_at, '[)')
                """)).as("no booking or hold inside maintenance").isZero();
    }

    @Test
    void aWaiterWhoseTimeIsNowInMaintenanceIsClosedAsIneligibleNotOffered() throws Exception {
        UUID[] ids = occupiedByAliceWithBobAndCarolWaiting(at(5, "10:00"), at(5, "11:00"));
        // maintenance that already exists over the time (legacy data inserted directly: the rule would refuse it over Alice's booking)
        addMaintenance(resourceId, day(5) + "T10:00:00Z", day(5) + "T11:00:00Z", "Legacy closure");

        cancelReservation(alice, ids[0]).andExpect(status().isOk());

        assertThat(entryStatus(ids[1])).as("Bob is not offered a time that is closed").isEqualTo("INELIGIBLE");
        assertThat(entryStatus(ids[2])).isEqualTo("INELIGIBLE");
        assertThat(count("select count(*) from reservations where status = 'OFFERED'")).isZero();
    }
}
