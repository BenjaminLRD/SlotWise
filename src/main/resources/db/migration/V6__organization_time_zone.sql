-- The time zone an organization (a campus) lives in. It is the default for new resources and the zone the
-- organization's own pages name; every resource still carries its own zone, and instants stay UTC everywhere.
-- Additive: existing organizations keep behaving as before (UTC), nothing is rewritten.
ALTER TABLE organizations ADD COLUMN time_zone varchar(64) NOT NULL DEFAULT 'UTC';
