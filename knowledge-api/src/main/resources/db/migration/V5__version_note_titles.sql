-- Only replace the item-level table on installations without notes.
LOCK TABLE knowledge_item, note_metadata IN ACCESS EXCLUSIVE MODE;
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM knowledge_item WHERE type = 'NOTE')
        OR EXISTS (SELECT 1 FROM note_metadata) THEN
        RAISE EXCEPTION 'V5 requires an empty note store. Existing notes need a title backfill.';
    END IF;
END
$$;

CREATE TABLE note_version_metadata (
    knowledge_version_id UUID PRIMARY KEY REFERENCES knowledge_version(id) ON DELETE CASCADE,
    title VARCHAR NOT NULL
);

DROP TABLE note_metadata;
