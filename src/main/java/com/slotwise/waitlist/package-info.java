/**
 * Waitlists with an offer-and-accept model. A user waits for an exact occupied interval; when it frees up, the
 * earliest eligible waiter receives a temporary hold (a reservation in status OFFERED) and must accept it before
 * it expires. All overlap safety is the reservation module's exclusion constraint; this module adds the queue.
 * See {@code docs/waitlists.md}.
 */
package com.slotwise.waitlist;
