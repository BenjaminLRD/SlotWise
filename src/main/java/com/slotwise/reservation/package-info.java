/**
 * The reservation engine: policy-checked, idempotent booking, cancellation and history. PostgreSQL (the
 * {@code ex_reservations_no_overlap} exclusion constraint plus transactions) is the arbiter of overlaps; the
 * application only adds clear messages. Schedules, maintenance and availability arithmetic stay in the resource
 * module. See {@code docs/reservations.md}.
 */
package com.slotwise.reservation;
