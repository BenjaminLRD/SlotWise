package com.slotwise.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.jayway.jsonpath.JsonPath;
import com.slotwise.waitlist.WaitlistIntegrationTest;

/** The in-application inbox: delivery, isolation between users, and read state. */
class NotificationIT extends WaitlistIntegrationTest {

    private UUID offerToBob() throws Exception {
        UUID[] ids = occupiedByAliceWithBobAndCarolWaiting(at(5, "10:00"), at(5, "11:00"));
        cancelReservation(alice, ids[0]).andExpect(status().isOk());
        return ids[1];
    }

    @Test
    void theOfferedUserFindsTheOfferInTheirInboxWithALinkToTheEntry() throws Exception {
        UUID entry = offerToBob();

        getAs(bob, "/api/v1/notifications/me").andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].type").value("WAITLIST_OFFER"))
                .andExpect(jsonPath("$.content[0].link").value("/waitlist/" + entry))
                .andExpect(jsonPath("$.content[0].read").value(false))
                .andExpect(jsonPath("$.content[0].message").value(org.hamcrest.Matchers.containsString("Lab")));
        getAs(bob, "/api/v1/notifications/me/unread-count").andExpect(jsonPath("$.unread").value(1));
    }

    @Test
    void peopleOnlyEverSeeTheirOwnNotifications() throws Exception {
        offerToBob();

        getAs(carol, "/api/v1/notifications/me").andExpect(jsonPath("$.totalElements").value(0));
        getAs(alice, "/api/v1/notifications/me").andExpect(jsonPath("$.totalElements").value(0));
        getAs(carol, "/api/v1/notifications/me/unread-count").andExpect(jsonPath("$.unread").value(0));
    }

    @Test
    void markingReadIsIdempotentAndOnlyWorksOnYourOwn() throws Exception {
        offerToBob();
        String body = getAs(bob, "/api/v1/notifications/me").andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(body, "$.content[0].id");

        postAs(carol, "/api/v1/notifications/" + id + "/read", "{}").andExpect(status().isNotFound()); // not hers
        getAs(bob, "/api/v1/notifications/me/unread-count").andExpect(jsonPath("$.unread").value(1));

        postAs(bob, "/api/v1/notifications/" + id + "/read", "{}").andExpect(status().isNoContent());
        postAs(bob, "/api/v1/notifications/" + id + "/read", "{}").andExpect(status().isNoContent());
        getAs(bob, "/api/v1/notifications/me/unread-count").andExpect(jsonPath("$.unread").value(0));
        getAs(bob, "/api/v1/notifications/me").andExpect(jsonPath("$.content[0].read").value(true));
        postAs(bob, "/api/v1/notifications/" + UUID.randomUUID() + "/read", "{}").andExpect(status().isNotFound());
    }

    @Test
    void markAllReadClearsTheCounter() throws Exception {
        UUID entry = offerToBob();
        expireOffer(entry);
        runWorker(); // Bob's offer expires: a second notification

        getAs(bob, "/api/v1/notifications/me/unread-count").andExpect(jsonPath("$.unread").value(2));
        postAs(bob, "/api/v1/notifications/read-all", "{}").andExpect(status().isNoContent());
        getAs(bob, "/api/v1/notifications/me/unread-count").andExpect(jsonPath("$.unread").value(0));
        // Carol was not affected: she received her own offer.
        getAs(carol, "/api/v1/notifications/me/unread-count").andExpect(jsonPath("$.unread").value(1));
    }

    @Test
    void anExpiryProducesAnExpiredNotificationNewestFirst() throws Exception {
        UUID entry = offerToBob();
        expireOffer(entry);
        runWorker();

        getAs(bob, "/api/v1/notifications/me").andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.content[0].type").value("WAITLIST_OFFER_EXPIRED"))
                .andExpect(jsonPath("$.content[1].type").value("WAITLIST_OFFER"));
    }

    @Test
    void aNotificationIsNotWrittenWhenTheEventItDescribesRollsBack() throws Exception {
        UUID[] ids = occupiedByAliceWithBobAndCarolWaiting(at(5, "10:00"), at(5, "11:00"));
        // Cancelling by someone who may not: the request fails and nothing at all is sent.
        cancelReservation(carol, ids[0]).andExpect(status().isForbidden());

        assertThat(count("select count(*) from notifications")).isZero();
    }

    @Test
    void theInboxNeedsASession() throws Exception {
        getAs(null, "/api/v1/notifications/me").andExpect(status().isUnauthorized());
        getAs(null, "/api/v1/notifications/me/unread-count").andExpect(status().isUnauthorized());
    }
}
