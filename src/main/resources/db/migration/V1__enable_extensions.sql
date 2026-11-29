-- Baseline migration.
-- btree_gist lets a GiST exclusion constraint combine equality on a column (e.g. resource_id)
-- with range overlap (&&) on a tstzrange. The reservation engine will rely on it to guarantee that
-- two active reservations of the same resource can never overlap, regardless of application bugs.
CREATE EXTENSION IF NOT EXISTS btree_gist;
