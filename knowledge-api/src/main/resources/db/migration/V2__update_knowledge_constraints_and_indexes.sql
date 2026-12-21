-- The revised schema removes this timestamp. Never discard existing values.
LOCK TABLE decision_metadata IN ACCESS EXCLUSIVE MODE;
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM decision_metadata WHERE created_at IS NOT NULL) THEN
        RAISE EXCEPTION 'Preserve existing decision timestamps before removing decision_metadata.created_at';
    END IF;
END
$$;

ALTER TABLE decision_metadata DROP COLUMN created_at;

ALTER TABLE knowledge_version ALTER COLUMN content_hash SET NOT NULL;
ALTER TABLE knowledge_attributes
    ALTER COLUMN attributes SET DEFAULT '{}'::jsonb,
    ALTER COLUMN attributes SET NOT NULL;

-- The composite primary key already makes both knowledge_tag columns non-null.
-- Recreate the existing foreign keys with cascading deletes.
ALTER TABLE knowledge_version
    DROP CONSTRAINT knowledge_version_knowledge_item_id_fkey,
    ADD CONSTRAINT knowledge_version_knowledge_item_id_fkey
        FOREIGN KEY (knowledge_item_id) REFERENCES knowledge_item(id) ON DELETE CASCADE;

ALTER TABLE note_metadata
    DROP CONSTRAINT note_metadata_knowledge_item_id_fkey,
    ADD CONSTRAINT note_metadata_knowledge_item_id_fkey
        FOREIGN KEY (knowledge_item_id) REFERENCES knowledge_item(id) ON DELETE CASCADE;

ALTER TABLE document_metadata
    DROP CONSTRAINT document_metadata_knowledge_item_id_fkey,
    ADD CONSTRAINT document_metadata_knowledge_item_id_fkey
        FOREIGN KEY (knowledge_item_id) REFERENCES knowledge_item(id) ON DELETE CASCADE;

ALTER TABLE document_text
    DROP CONSTRAINT document_text_knowledge_item_id_fkey,
    ADD CONSTRAINT document_text_knowledge_item_id_fkey
        FOREIGN KEY (knowledge_item_id) REFERENCES knowledge_item(id) ON DELETE CASCADE;

ALTER TABLE decision_metadata
    DROP CONSTRAINT decision_metadata_knowledge_item_id_fkey,
    ADD CONSTRAINT decision_metadata_knowledge_item_id_fkey
        FOREIGN KEY (knowledge_item_id) REFERENCES knowledge_item(id) ON DELETE CASCADE;

ALTER TABLE decision_options
    DROP CONSTRAINT decision_options_knowledge_item_id_fkey,
    ADD CONSTRAINT decision_options_knowledge_item_id_fkey
        FOREIGN KEY (knowledge_item_id) REFERENCES knowledge_item(id) ON DELETE CASCADE;

ALTER TABLE knowledge_tag
    DROP CONSTRAINT knowledge_tag_knowledge_item_id_fkey,
    ADD CONSTRAINT knowledge_tag_knowledge_item_id_fkey
        FOREIGN KEY (knowledge_item_id) REFERENCES knowledge_item(id) ON DELETE CASCADE,
    DROP CONSTRAINT knowledge_tag_tag_id_fkey,
    ADD CONSTRAINT knowledge_tag_tag_id_fkey
        FOREIGN KEY (tag_id) REFERENCES tag(id) ON DELETE CASCADE;

ALTER TABLE knowledge_attributes
    DROP CONSTRAINT knowledge_attributes_knowledge_item_id_fkey,
    ADD CONSTRAINT knowledge_attributes_knowledge_item_id_fkey
        FOREIGN KEY (knowledge_item_id) REFERENCES knowledge_item(id) ON DELETE CASCADE;

ALTER TABLE knowledge_search
    DROP CONSTRAINT knowledge_search_knowledge_item_id_fkey,
    ADD CONSTRAINT knowledge_search_knowledge_item_id_fkey
        FOREIGN KEY (knowledge_item_id) REFERENCES knowledge_item(id) ON DELETE CASCADE;

-- The primary key already indexes knowledge_item_id as its leading column.
DROP INDEX idx_knowledge_tag_item;
CREATE INDEX idx_outbox_event_status_created ON outbox_event (status, created_at);
