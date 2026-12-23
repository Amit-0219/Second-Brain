-- A legacy document or decision has no reliable mapping to individual versions.
-- Stop before removing any data if this installation needs a custom backfill.
LOCK TABLE knowledge_item, knowledge_version, note_version_metadata,
    decision_metadata, decision_options, document_metadata, document_text
    IN ACCESS EXCLUSIVE MODE;

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM decision_metadata)
        OR EXISTS (SELECT 1 FROM decision_options)
        OR EXISTS (SELECT 1 FROM document_metadata)
        OR EXISTS (SELECT 1 FROM document_text)
        OR EXISTS (
            SELECT 1 FROM knowledge_version v
            JOIN knowledge_item i ON i.id = v.knowledge_item_id
            LEFT JOIN note_version_metadata n ON n.knowledge_version_id = v.id
            WHERE i.type <> 'NOTE' OR n.knowledge_version_id IS NULL
        ) THEN
        RAISE EXCEPTION 'V6 requires a manual backfill for non-note versions, missing note titles or legacy document/decision data';
    END IF;
END
$$;

ALTER TABLE note_version_metadata RENAME TO note_version;
ALTER TABLE note_version ADD COLUMN content TEXT;
UPDATE note_version n SET content = v.content
FROM knowledge_version v WHERE v.id = n.knowledge_version_id;
ALTER TABLE note_version ALTER COLUMN content SET NOT NULL;

-- Match ContentHashes.note: each UTF-8 field starts with a big-endian byte count.
UPDATE knowledge_version v
SET content_hash = encode(sha256(
    int4send(octet_length(convert_to(n.title, 'UTF8'))) || convert_to(n.title, 'UTF8') ||
    int4send(octet_length(convert_to(n.content, 'UTF8'))) || convert_to(n.content, 'UTF8')
), 'hex')
FROM note_version n WHERE n.knowledge_version_id = v.id;
ALTER TABLE knowledge_version DROP COLUMN content;

DROP TABLE decision_options, decision_metadata, document_text, document_metadata;

CREATE TABLE decision_version (
    knowledge_version_id UUID PRIMARY KEY REFERENCES knowledge_version(id) ON DELETE CASCADE,
    problem_statement TEXT NOT NULL,
    chosen_option TEXT,
    rationale TEXT
);

CREATE TABLE decision_version_options (
    id UUID PRIMARY KEY,
    knowledge_version_id UUID NOT NULL REFERENCES decision_version(knowledge_version_id) ON DELETE CASCADE,
    name TEXT NOT NULL,
    advantages TEXT,
    disadvantages TEXT,
    rejection_reason TEXT
);

CREATE TABLE document_version (
    knowledge_version_id UUID PRIMARY KEY REFERENCES knowledge_version(id) ON DELETE CASCADE,
    filename VARCHAR NOT NULL,
    mime_type VARCHAR NOT NULL,
    storage_path VARCHAR NOT NULL
);

CREATE TABLE document_text (
    knowledge_version_id UUID PRIMARY KEY REFERENCES document_version(knowledge_version_id) ON DELETE CASCADE,
    extracted_text TEXT
);
