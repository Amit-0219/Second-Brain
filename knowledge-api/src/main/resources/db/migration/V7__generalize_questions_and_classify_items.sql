ALTER TABLE knowledge_item ADD COLUMN classification VARCHAR(20);

UPDATE knowledge_item
SET type = 'QUESTION_ANSWER', classification = 'DECISION'
WHERE type = 'DECISION';

ALTER TABLE knowledge_item
    ADD CONSTRAINT knowledge_item_type_check
        CHECK (type IN ('NOTE', 'QUESTION_ANSWER', 'DOCUMENT')),
    ADD CONSTRAINT knowledge_item_classification_check
        CHECK (classification IN ('FACT', 'PREFERENCE', 'DECISION'));

-- Keep version IDs, content hashes, option IDs and cascading references intact.
ALTER TABLE decision_version RENAME TO question_version;
ALTER TABLE question_version RENAME COLUMN problem_statement TO question;
ALTER TABLE question_version RENAME COLUMN chosen_option TO answer;
ALTER TABLE question_version RENAME CONSTRAINT decision_version_pkey TO question_version_pkey;
ALTER TABLE question_version RENAME CONSTRAINT decision_version_knowledge_version_id_fkey
    TO question_version_knowledge_version_id_fkey;

ALTER TABLE decision_version_options RENAME TO question_version_options;
ALTER TABLE question_version_options RENAME CONSTRAINT decision_version_options_pkey
    TO question_version_options_pkey;
ALTER TABLE question_version_options RENAME CONSTRAINT decision_version_options_knowledge_version_id_fkey
    TO question_version_options_knowledge_version_id_fkey;

-- Reject duplicates rather than silently discarding an option or its reasoning.
ALTER TABLE question_version_options
    ADD CONSTRAINT question_version_options_unique_name UNIQUE (knowledge_version_id, name);
