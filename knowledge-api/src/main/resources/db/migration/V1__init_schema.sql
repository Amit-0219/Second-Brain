-- =========================
-- CORE
-- =========================

CREATE TABLE knowledge_item (
                                id UUID PRIMARY KEY,
                                type VARCHAR(20) NOT NULL,
                                status VARCHAR(20) NOT NULL,
                                created_at TIMESTAMP NOT NULL,
                                created_by VARCHAR
);

-- =========================
-- VERSIONED CONTENT
-- =========================

CREATE TABLE knowledge_version (
                                   id UUID PRIMARY KEY,
                                   knowledge_item_id UUID NOT NULL
                                       REFERENCES knowledge_item(id)
                                           ON DELETE CASCADE,
                                   version_number INT NOT NULL,
                                   content TEXT NOT NULL,
                                   content_hash VARCHAR NOT NULL,
                                   created_at TIMESTAMP NOT NULL,
                                   UNIQUE (knowledge_item_id, version_number)
);

-- =========================
-- NOTE METADATA
-- =========================

CREATE TABLE note_metadata (
                               knowledge_item_id UUID PRIMARY KEY
                                   REFERENCES knowledge_item(id)
                                       ON DELETE CASCADE,
                               title VARCHAR NOT NULL
);

-- =========================
-- DOCUMENTS
-- =========================

CREATE TABLE document_metadata (
                                   knowledge_item_id UUID PRIMARY KEY
                                       REFERENCES knowledge_item(id)
                                           ON DELETE CASCADE,
                                   filename VARCHAR NOT NULL,
                                   mime_type VARCHAR NOT NULL,
                                   storage_path VARCHAR NOT NULL
);

CREATE TABLE document_text (
                               knowledge_item_id UUID PRIMARY KEY
                                   REFERENCES knowledge_item(id)
                                       ON DELETE CASCADE,
                               extracted_text TEXT
);

-- =========================
-- DECISIONS
-- =========================

CREATE TABLE decision_metadata (
                                   knowledge_item_id UUID PRIMARY KEY
                                       REFERENCES knowledge_item(id)
                                           ON DELETE CASCADE,
                                   problem_statement TEXT NOT NULL,
                                   chosen_option TEXT NOT NULL,
                                   rationale_text TEXT
);

CREATE TABLE decision_options (
                                  id UUID PRIMARY KEY,
                                  knowledge_item_id UUID NOT NULL
                                      REFERENCES knowledge_item(id)
                                          ON DELETE CASCADE,
                                  option_text TEXT NOT NULL
);

-- =========================
-- TAGS
-- =========================

CREATE TABLE tag (
                     id UUID PRIMARY KEY,
                     name VARCHAR NOT NULL UNIQUE
);

CREATE TABLE knowledge_tag (
                               knowledge_item_id UUID NOT NULL
                                   REFERENCES knowledge_item(id)
                                       ON DELETE CASCADE,
                               tag_id UUID NOT NULL
                                   REFERENCES tag(id)
                                       ON DELETE CASCADE,
                               PRIMARY KEY (knowledge_item_id, tag_id)
);

-- =========================
-- ATTRIBUTES
-- =========================

CREATE TABLE knowledge_attributes (
                                      knowledge_item_id UUID PRIMARY KEY
                                          REFERENCES knowledge_item(id)
                                              ON DELETE CASCADE,
                                      attributes JSONB NOT NULL DEFAULT '{}'::jsonb
);

-- =========================
-- SEARCH
-- =========================

CREATE TABLE knowledge_search (
                                  knowledge_item_id UUID PRIMARY KEY
                                      REFERENCES knowledge_item(id)
                                          ON DELETE CASCADE,
                                  search_vector TSVECTOR NOT NULL
);

-- =========================
-- AUDIT
-- =========================

CREATE TABLE audit_log (
                           id UUID PRIMARY KEY,
                           entity_type VARCHAR NOT NULL,
                           entity_id UUID NOT NULL,
                           action VARCHAR NOT NULL,
                           before_state JSONB,
                           after_state JSONB,
                           created_at TIMESTAMP NOT NULL
);

-- =========================
-- OUTBOX
-- =========================

CREATE TABLE outbox_event (
                              id UUID PRIMARY KEY,
                              event_type VARCHAR NOT NULL,
                              payload JSONB NOT NULL,
                              status VARCHAR NOT NULL,
                              created_at TIMESTAMP NOT NULL
);

-- =========================
-- INDEXES
-- =========================

CREATE INDEX idx_knowledge_item_type_status
    ON knowledge_item (type, status);

CREATE INDEX idx_knowledge_version_latest
    ON knowledge_version (knowledge_item_id, version_number DESC);

CREATE INDEX idx_tag_name
    ON tag (name);

CREATE INDEX idx_knowledge_tag_tag
    ON knowledge_tag (tag_id);

CREATE INDEX idx_knowledge_attributes_gin
    ON knowledge_attributes USING GIN (attributes);

CREATE INDEX idx_knowledge_search_gin
    ON knowledge_search USING GIN (search_vector);

CREATE INDEX idx_outbox_event_status_created
    ON outbox_event (status, created_at);