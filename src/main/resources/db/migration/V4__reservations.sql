-- Reservation engine: policies and reservations. btree_gist comes from V1.

-- Per-resource booking rules. A resource without a row uses the application defaults
-- (ReservationPolicy.DEFAULTS); a row exists once an administrator has configured the resource.
CREATE TABLE reservation_policies (
    resource_id                 uuid PRIMARY KEY REFERENCES resources (id) ON DELETE RESTRICT,
    min_duration_minutes        integer     NOT NULL,
    max_duration_minutes        integer     NOT NULL,
    slot_minutes                integer     NOT NULL,   -- start times and durations are multiples of this
    max_advance_days            integer     NOT NULL,   -- how far ahead a booking may start
    min_notice_minutes          integer     NOT NULL,   -- earliest start, counted from now
    cancellation_cutoff_minutes integer     NOT NULL,   -- owners cannot cancel closer to the start than this
    max_active_per_user         integer     NOT NULL,   -- confirmed, not yet ended, per user and resource
    updated_by                  uuid        REFERENCES users (id) ON DELETE SET NULL,
    created_at                  timestamptz NOT NULL DEFAULT now(),
    updated_at                  timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT ck_policy_slot CHECK (slot_minutes BETWEEN 1 AND 1440),
    CONSTRAINT ck_policy_duration CHECK (min_duration_minutes >= 1 AND min_duration_minutes <= max_duration_minutes
                                         AND max_duration_minutes <= 1440),
    CONSTRAINT ck_policy_multiples CHECK (min_duration_minutes % slot_minutes = 0 AND max_duration_minutes % slot_minutes = 0),
    CONSTRAINT ck_policy_advance CHECK (max_advance_days BETWEEN 1 AND 730),
    CONSTRAINT ck_policy_notice CHECK (min_notice_minutes BETWEEN 0 AND 10080),
    CONSTRAINT ck_policy_cutoff CHECK (cancellation_cutoff_minutes BETWEEN 0 AND 43200),
    CONSTRAINT ck_policy_active_limit CHECK (max_active_per_user BETWEEN 1 AND 100)
);

-- A reservation holds a whole resource exclusively for [starts_at, ends_at). History is never deleted:
-- every reference is RESTRICT, and cancelling only changes the status.
CREATE TABLE reservations (
    id                   uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id      uuid         NOT NULL,
    resource_id          uuid         NOT NULL,
    user_id              uuid         NOT NULL REFERENCES users (id) ON DELETE RESTRICT,
    starts_at            timestamptz  NOT NULL,
    ends_at              timestamptz  NOT NULL,
    status               varchar(20)  NOT NULL DEFAULT 'CONFIRMED',
    cancelled_at         timestamptz,
    cancelled_by         uuid         REFERENCES users (id) ON DELETE SET NULL,
    cancellation_reason  varchar(500),
    -- Idempotency: the client's key and a SHA-256 fingerprint of the request that created this row.
    idempotency_key      varchar(100) NOT NULL,
    request_fingerprint  varchar(64)  NOT NULL,
    created_at           timestamptz  NOT NULL DEFAULT now(),
    updated_at           timestamptz  NOT NULL DEFAULT now(),
    -- The reservation's organization is always the resource's organization.
    CONSTRAINT fk_reservations_resource FOREIGN KEY (resource_id, organization_id)
        REFERENCES resources (id, organization_id) ON DELETE RESTRICT,
    CONSTRAINT ck_reservations_interval CHECK (ends_at > starts_at),
    CONSTRAINT ck_reservations_status CHECK (status IN ('CONFIRMED', 'CANCELLED')),
    CONSTRAINT ck_reservations_cancellation CHECK ((status = 'CANCELLED') = (cancelled_at IS NOT NULL)),
    -- Keys are scoped to the user; the same key for another user is independent.
    CONSTRAINT uq_reservations_user_idempotency UNIQUE (user_id, idempotency_key),
    -- THE concurrency guarantee: no two CONFIRMED reservations of one resource may overlap. Cancelled
    -- reservations are outside the constraint, so they stop blocking the moment they are cancelled.
    CONSTRAINT ex_reservations_no_overlap EXCLUDE USING gist (
        resource_id WITH =,
        tstzrange(starts_at, ends_at, '[)') WITH &&) WHERE (status = 'CONFIRMED')
);

CREATE INDEX ix_reservations_user_start ON reservations (user_id, starts_at DESC);
CREATE INDEX ix_reservations_resource_start ON reservations (resource_id, starts_at);
CREATE INDEX ix_reservations_organization ON reservations (organization_id, starts_at);
