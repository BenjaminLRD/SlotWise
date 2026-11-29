-- Identity and organization management.
-- gen_random_uuid() is built into PostgreSQL 13+.

CREATE TABLE users (
    id            uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    email         varchar(254)  NOT NULL,           -- stored normalized (NFKC, trimmed, lower case)
    password_hash varchar(100)  NOT NULL,           -- never the plaintext password
    full_name     varchar(100)  NOT NULL,
    status        varchar(20)   NOT NULL DEFAULT 'ACTIVE',
    created_at    timestamptz   NOT NULL DEFAULT now(),
    updated_at    timestamptz   NOT NULL DEFAULT now(),
    CONSTRAINT uq_users_email UNIQUE (email),
    CONSTRAINT ck_users_status CHECK (status IN ('ACTIVE', 'DISABLED')),
    CONSTRAINT ck_users_full_name CHECK (btrim(full_name) <> '')
);

CREATE TABLE organizations (
    id          uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    name        varchar(120)  NOT NULL,
    slug        varchar(63)   NOT NULL,
    description varchar(1000),
    status      varchar(20)   NOT NULL DEFAULT 'ACTIVE',
    created_at  timestamptz   NOT NULL DEFAULT now(),
    updated_at  timestamptz   NOT NULL DEFAULT now(),
    CONSTRAINT uq_organizations_slug UNIQUE (slug),
    CONSTRAINT ck_organizations_slug CHECK (slug ~ '^[a-z0-9]+(-[a-z0-9]+)*$'),
    CONSTRAINT ck_organizations_status CHECK (status IN ('ACTIVE', 'SUSPENDED')),
    CONSTRAINT ck_organizations_name CHECK (btrim(name) <> '')
);

-- Roles are scoped to an organization: one row per (organization, user).
CREATE TABLE organization_members (
    id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id uuid        NOT NULL REFERENCES organizations (id) ON DELETE CASCADE,
    user_id         uuid        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    role            varchar(20) NOT NULL,
    status          varchar(20) NOT NULL DEFAULT 'ACTIVE',
    created_at      timestamptz NOT NULL DEFAULT now(),
    updated_at      timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uq_organization_members_org_user UNIQUE (organization_id, user_id),
    CONSTRAINT ck_organization_members_role CHECK (role IN ('USER', 'RESOURCE_MANAGER', 'ADMIN')),
    CONSTRAINT ck_organization_members_status CHECK (status IN ('ACTIVE', 'INACTIVE'))
);

-- "Which organizations does this user belong to?"
CREATE INDEX ix_organization_members_user ON organization_members (user_id);
-- Fast last-administrator check.
CREATE INDEX ix_organization_members_active_admins ON organization_members (organization_id)
    WHERE role = 'ADMIN' AND status = 'ACTIVE';
