-- Resource management: resources, manager assignments, weekly schedules, maintenance periods.
-- Requires btree_gist (enabled in V1) for the exclusion constraints below.

-- A time-of-day range, so that schedule intervals can be compared with the && (overlap) operator.
CREATE TYPE timerange AS RANGE (subtype = time);

-- ---------------------------------------------------------------------------------------------------
-- Resources. Deleted through deactivation (status INACTIVE), never physically, so that future
-- reservations can keep referencing them. ON DELETE RESTRICT on the organization enforces that too.
-- ---------------------------------------------------------------------------------------------------
CREATE TABLE resources (
    id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id uuid          NOT NULL REFERENCES organizations (id) ON DELETE RESTRICT,
    name            varchar(120)  NOT NULL,
    description     varchar(1000),
    category        varchar(50)   NOT NULL,                 -- free text, organization-defined (see docs)
    location        varchar(120),
    capacity        integer       NOT NULL,
    time_zone       varchar(64)   NOT NULL,                 -- IANA region id, e.g. Europe/Berlin
    status          varchar(20)   NOT NULL DEFAULT 'ACTIVE',
    created_at      timestamptz   NOT NULL DEFAULT now(),
    updated_at      timestamptz   NOT NULL DEFAULT now(),
    -- Lets child tables carry organization_id in a composite foreign key (see assignments).
    CONSTRAINT uq_resources_id_organization UNIQUE (id, organization_id),
    CONSTRAINT ck_resources_name CHECK (btrim(name) <> ''),
    CONSTRAINT ck_resources_category CHECK (btrim(category) <> ''),
    CONSTRAINT ck_resources_capacity CHECK (capacity BETWEEN 1 AND 100000),
    CONSTRAINT ck_resources_time_zone CHECK (btrim(time_zone) <> ''),
    CONSTRAINT ck_resources_status CHECK (status IN ('ACTIVE', 'INACTIVE', 'UNDER_MAINTENANCE'))
);

-- Names are unique per organization, ignoring case.
CREATE UNIQUE INDEX uq_resources_org_name ON resources (organization_id, lower(name));
CREATE INDEX ix_resources_org_status ON resources (organization_id, status);
CREATE INDEX ix_resources_org_category ON resources (organization_id, lower(category));

-- ---------------------------------------------------------------------------------------------------
-- Resource manager assignments. Distinct from the organization role: a RESOURCE_MANAGER member may
-- manage only the resources listed here.
-- Both composite foreign keys keep the row inside one organization: the resource and the user must
-- belong to the stored organization_id, and the user must be a member of it. Removing a member removes
-- their assignments.
-- ---------------------------------------------------------------------------------------------------
CREATE TABLE resource_manager_assignments (
    id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id uuid        NOT NULL,
    resource_id     uuid        NOT NULL,
    user_id         uuid        NOT NULL,
    assigned_by     uuid        REFERENCES users (id) ON DELETE SET NULL,
    created_at      timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uq_resource_manager_assignments UNIQUE (resource_id, user_id),
    CONSTRAINT fk_assignments_resource FOREIGN KEY (resource_id, organization_id)
        REFERENCES resources (id, organization_id) ON DELETE CASCADE,
    CONSTRAINT fk_assignments_member FOREIGN KEY (organization_id, user_id)
        REFERENCES organization_members (organization_id, user_id) ON DELETE CASCADE
);

CREATE INDEX ix_assignments_user ON resource_manager_assignments (user_id);

-- ---------------------------------------------------------------------------------------------------
-- Recurring weekly operating hours, in the resource's local time. A day without rows is closed.
-- day_of_week follows ISO-8601 (1 = Monday ... 7 = Sunday). Intervals are half-open [opens, closes):
-- adjacent intervals are fine, overlapping ones are rejected by the exclusion constraint.
-- ---------------------------------------------------------------------------------------------------
CREATE TABLE resource_schedules (
    id          uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    resource_id uuid        NOT NULL REFERENCES resources (id) ON DELETE CASCADE,
    day_of_week smallint    NOT NULL,
    opens_at    time        NOT NULL,
    closes_at   time        NOT NULL,
    CONSTRAINT ck_resource_schedules_day CHECK (day_of_week BETWEEN 1 AND 7),
    CONSTRAINT ck_resource_schedules_order CHECK (opens_at < closes_at),
    -- No overnight intervals: the latest closing time is 23:59, and whole minutes only.
    CONSTRAINT ck_resource_schedules_day_bounds CHECK (closes_at <= time '23:59'),
    CONSTRAINT ck_resource_schedules_minutes CHECK (
        extract(second FROM opens_at) = 0 AND extract(second FROM closes_at) = 0),
    CONSTRAINT ex_resource_schedules_no_overlap EXCLUDE USING gist (
        resource_id WITH =,
        day_of_week WITH =,
        timerange(opens_at, closes_at, '[)') WITH &&)
);

-- ---------------------------------------------------------------------------------------------------
-- Maintenance / closure periods: absolute instants, half-open [starts_at, ends_at).
-- Cancelling sets cancelled_at (history is kept); cancelled rows are exempt from the overlap rule.
-- ---------------------------------------------------------------------------------------------------
CREATE TABLE resource_maintenance (
    id           uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    resource_id  uuid         NOT NULL REFERENCES resources (id) ON DELETE RESTRICT,
    starts_at    timestamptz  NOT NULL,
    ends_at      timestamptz  NOT NULL,
    reason       varchar(500) NOT NULL,
    created_by   uuid         REFERENCES users (id) ON DELETE SET NULL,
    cancelled_at timestamptz,
    created_at   timestamptz  NOT NULL DEFAULT now(),
    updated_at   timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT ck_resource_maintenance_interval CHECK (ends_at > starts_at),
    CONSTRAINT ck_resource_maintenance_reason CHECK (btrim(reason) <> ''),
    CONSTRAINT ex_resource_maintenance_no_overlap EXCLUDE USING gist (
        resource_id WITH =,
        tstzrange(starts_at, ends_at, '[)') WITH &&) WHERE (cancelled_at IS NULL)
);

CREATE INDEX ix_resource_maintenance_resource_start ON resource_maintenance (resource_id, starts_at);
