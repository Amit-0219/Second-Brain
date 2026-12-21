-- Interpret any existing timestamps as UTC regardless of the session time zone.
ALTER TABLE knowledge_item
    ALTER COLUMN created_at TYPE TIMESTAMPTZ USING created_at AT TIME ZONE 'UTC';

ALTER TABLE knowledge_version
    ALTER COLUMN created_at TYPE TIMESTAMPTZ USING created_at AT TIME ZONE 'UTC',
    ADD CONSTRAINT knowledge_version_number_positive CHECK (version_number > 0);

ALTER TABLE audit_log
    ALTER COLUMN created_at TYPE TIMESTAMPTZ USING created_at AT TIME ZONE 'UTC';

ALTER TABLE outbox_event
    ALTER COLUMN created_at TYPE TIMESTAMPTZ USING created_at AT TIME ZONE 'UTC';

-- UNIQUE (name) already provides a B-tree index on tag.name.
DROP INDEX idx_tag_name;
