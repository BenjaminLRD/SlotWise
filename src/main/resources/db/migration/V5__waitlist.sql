-- Waitlists, offer holds and in-application notifications. Additive: V1-V4 are untouched.

-- ---------------------------------------------------------------------------------------------------
-- 1. Reservation offer holds.
--    A waitlist offer is a reservation in status OFFERED. It blocks its interval exactly like a CONFIRMED
--    one (the exclusion constraint below covers both), carries an expiry, and becomes CONFIRMED only when the
--    offered user accepts. CANCELLED rows (declined / expired holds) stay as history and block nothing.
-- ---------------------------------------------------------------------------------------------------
ALTER TABLE reservations ADD COLUMN offer_expires_at timestamptz;

ALTER TABLE reservations DROP CONSTRAINT ck_reservations_status;
ALTER TABLE reservations ADD CONSTRAINT ck_reservations_status
    CHECK (status IN ('CONFIRMED', 'OFFERED', 'CANCELLED'));
ALTER TABLE reservations ADD CONSTRAINT ck_reservations_offer_expiry
    CHECK (status <> 'OFFERED' OR offer_expires_at IS NOT NULL);

-- The overlap guarantee now covers holds as well. Same name, so existing error translation keeps working.
ALTER TABLE reservations DROP CONSTRAINT ex_reservations_no_overlap;
ALTER TABLE reservations ADD CONSTRAINT ex_reservations_no_overlap EXCLUDE USING gist (
    resource_id WITH =,
    tstzrange(starts_at, ends_at, '[)') WITH &&) WHERE (status IN ('CONFIRMED', 'OFFERED'));

-- ---------------------------------------------------------------------------------------------------
-- 2. Waitlist entries. A request to be offered one exact interval of one resource, in FIFO order.
--    History is kept: entries are never deleted, they reach a terminal status.
-- ---------------------------------------------------------------------------------------------------
CREATE TABLE waitlist_entries (
    id               uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id  uuid         NOT NULL,
    resource_id      uuid         NOT NULL,
    user_id          uuid         NOT NULL REFERENCES users (id) ON DELETE RESTRICT,
    starts_at        timestamptz  NOT NULL,
    ends_at          timestamptz  NOT NULL,
    status           varchar(20)  NOT NULL DEFAULT 'WAITING',
    offered_at       timestamptz,
    offer_expires_at timestamptz,
    reservation_id   uuid         REFERENCES reservations (id) ON DELETE RESTRICT,  -- the hold / confirmed booking
    closed_at        timestamptz,
    close_reason     varchar(40),
    close_detail     varchar(300),
    created_at       timestamptz  NOT NULL DEFAULT now(),
    updated_at       timestamptz  NOT NULL DEFAULT now(),
    -- The entry's organization is always the resource's organization.
    CONSTRAINT fk_waitlist_resource FOREIGN KEY (resource_id, organization_id)
        REFERENCES resources (id, organization_id) ON DELETE RESTRICT,
    CONSTRAINT ck_waitlist_interval CHECK (ends_at > starts_at),
    CONSTRAINT ck_waitlist_status CHECK (status IN ('WAITING', 'OFFERED', 'BOOKED', 'EXPIRED', 'CANCELLED', 'INELIGIBLE')),
    -- Which columns each state must (not) have. Terminal states are final: they always carry closed_at.
    CONSTRAINT ck_waitlist_state CHECK (
           (status = 'WAITING' AND reservation_id IS NULL AND offer_expires_at IS NULL AND closed_at IS NULL)
        OR (status = 'OFFERED' AND reservation_id IS NOT NULL AND offer_expires_at IS NOT NULL AND closed_at IS NULL)
        OR (status = 'BOOKED'  AND reservation_id IS NOT NULL AND closed_at IS NOT NULL)
        OR (status IN ('EXPIRED', 'CANCELLED', 'INELIGIBLE') AND closed_at IS NOT NULL))
);

-- A user cannot have two active entries for the same resource and exact interval (concurrent joins included).
CREATE UNIQUE INDEX uq_waitlist_active_request ON waitlist_entries (user_id, resource_id, starts_at, ends_at)
    WHERE status IN ('WAITING', 'OFFERED');
-- A reservation is the hold / result of at most one entry.
CREATE UNIQUE INDEX uq_waitlist_reservation ON waitlist_entries (reservation_id) WHERE reservation_id IS NOT NULL;

-- FIFO queue of a resource, the offer-expiry sweep, the user's list, and manager lists.
CREATE INDEX ix_waitlist_queue ON waitlist_entries (resource_id, created_at, id) WHERE status = 'WAITING';
CREATE INDEX ix_waitlist_offer_expiry ON waitlist_entries (offer_expires_at) WHERE status = 'OFFERED';
CREATE INDEX ix_waitlist_user ON waitlist_entries (user_id, created_at DESC);
CREATE INDEX ix_waitlist_resource ON waitlist_entries (resource_id, status, created_at);

-- ---------------------------------------------------------------------------------------------------
-- 3. In-application notifications (no email, SMS or push). Written in the same transaction as the event.
-- ---------------------------------------------------------------------------------------------------
CREATE TABLE notifications (
    id          uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id     uuid         NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    type        varchar(40)  NOT NULL,
    title       varchar(120) NOT NULL,
    message     varchar(500) NOT NULL,
    link        varchar(200),
    created_at  timestamptz  NOT NULL DEFAULT now(),
    read_at     timestamptz
);

CREATE INDEX ix_notifications_user ON notifications (user_id, created_at DESC);
CREATE INDEX ix_notifications_unread ON notifications (user_id) WHERE read_at IS NULL;
