# SecondBrain — Database Schema

## 1. Overview

SecondBrain uses PostgreSQL as the primary source of truth for personal knowledge.

The schema is designed around:

- A common `knowledge_item` identity
- Versioned content
- Type-specific metadata
- Tags and flexible JSONB attributes
- Derived full-text search
- Audit history
- Transactional outbox events for asynchronous processing

The schema intentionally separates source-of-truth data from derived/search-oriented data.

## 2. Core Entity

### `knowledge_item`

The root entity representing a piece of knowledge.

| Column | Type | Constraints | Purpose |
|---|---|---|---|
| `id` | UUID | PK | Unique knowledge item identifier |
| `type` | VARCHAR(20) | NOT NULL | Storage type: `NOTE`, `QUESTION_ANSWER`, `DOCUMENT` |
| `classification` | VARCHAR(20) | Nullable | Meaning: `FACT`, `PREFERENCE`, `DECISION` |
| `status` | VARCHAR(20) | NOT NULL | Lifecycle status |
| `created_at` | TIMESTAMPTZ | NOT NULL | Time the knowledge item was created |
| `created_by` | VARCHAR | | Creator/source identifier |

Type determines how version data is stored. Classification is optional and independent of type. For example, a note or a question can express a preference. Classification and free-form tags belong to the item. Changing either leaves the content hash and version history unchanged.

## 3. Versioned Content

### `knowledge_version`

Identifies a version of a knowledge item. Its type-specific row stores the business data.

| Column | Type | Constraints | Purpose |
|---|---|---|---|
| `id` | UUID | PK | Unique version identifier |
| `knowledge_item_id` | UUID | FK, NOT NULL | Parent knowledge item |
| `version_number` | INT | NOT NULL, > 0 | Version sequence |
| `content_hash` | VARCHAR | NOT NULL | Hash used for content/change detection |
| `created_at` | TIMESTAMPTZ | NOT NULL | Time this version was created |

Unique constraint:

```text
(knowledge_item_id, version_number)
```

This guarantees that a knowledge item cannot have two versions with the same version number.

Example:

```text
knowledge_item
    id = A

knowledge_version
    A, version 1
    A, version 2
    A, version 3
```

`knowledge_item.created_at` represents creation of the overall item, while `knowledge_version.created_at` represents creation of a specific version.

### Content hashes

`content_hash` is a lowercase SHA-256 hex digest. Each text field uses a signed four-byte big-endian length followed by its UTF-8 bytes. Null has length -1 and an empty string has length 0. IDs, timestamps and version numbers are excluded.

- Notes include title and content.
- Questions include the question, answer, rationale and sorted option hashes. Each option hash covers name, advantages, disadvantages and rejection reason in that order. Reordering options leaves the hash unchanged. Repeated options retain their multiplicity.
- Documents include the SHA-256 hex checksum of the original file bytes, filename and MIME type. Storage path and extracted text are excluded.

Request hashes are separate. Notes with no classification or tags retain the original idempotency encoding. With metadata, the request hash also covers classification and the sorted, deduplicated tags.

## 4. Notes

### `note_version`

| Column | Type | Constraints | Purpose |
|---|---|---|---|
| `knowledge_version_id` | UUID | PK, FK | Parent knowledge version |
| `title` | VARCHAR | NOT NULL | Title at the time of the edit |
| `content` | TEXT | NOT NULL | Body at the time of the edit |

A change to either field creates a new version. Changing only classification or tags preserves the version and records an audit entry and a `KNOWLEDGE_METADATA_UPDATED` event. Unchanged updates produce no version, audit entry or outbox event.

### Note metadata

`POST /notes` and `PUT /notes/{id}` accept optional item metadata. For example, to create a note, send a fresh UUID in the `Idempotency-Key` header and this JSON body.

```json
{
  "title": "Pizza",
  "content": "I prefer thin crust wheat pizza.",
  "classification": "PREFERENCE",
  "tags": ["food", "pizza"]
}
```

For PUT, include the latest `expectedVersion` and send the full note. Omitting classification or sending null clears it. Omitting tags, sending null or sending an empty array clears the tags. Each tag must be non-blank. Exact duplicates and tag order are ignored.

Latest and historical note reads return current item metadata. Concurrent updates lock the item during the transaction. If two metadata-only updates use the same current version, the last successful PUT determines the metadata. A matching retry returns its original write response.

## 5. Documents

### `document_version`

| Column | Type | Constraints | Purpose |
|---|---|---|---|
| `knowledge_version_id` | UUID | PK, FK | Parent knowledge version |
| `filename` | VARCHAR | NOT NULL | User-facing filename |
| `mime_type` | VARCHAR | NOT NULL | File media type |
| `storage_path` | VARCHAR | NOT NULL | Location of the original file |

### `document_text`

| Column | Type | Constraints | Purpose |
|---|---|---|---|
| `knowledge_version_id` | UUID | PK, FK | Parent document version |
| `extracted_text` | TEXT | | Derived text for this file version |

## 6. Questions and answers

### `question_version`

| Column | Type | Constraints | Purpose |
|---|---|---|---|
| `knowledge_version_id` | UUID | PK, FK | Parent knowledge version |
| `question` | TEXT | NOT NULL | Question being asked |
| `answer` | TEXT | | Answer, if available |
| `rationale` | TEXT | | Reasoning behind the choice |

### `question_version_options`

| Column | Type | Constraints | Purpose |
|---|---|---|---|
| `id` | UUID | PK | Unique option row identifier |
| `knowledge_version_id` | UUID | FK, NOT NULL | Parent question version |
| `name` | TEXT | NOT NULL | Option considered |
| `advantages` | TEXT | | Benefits |
| `disadvantages` | TEXT | | Drawbacks |
| `rejection_reason` | TEXT | | Why the option was rejected |

Option names are unique within a version by `(knowledge_version_id, name)`. The same name can recur in other versions. If options are supplied, the application must validate that a non-null answer matches one of them.

Completion is derived per version. A null answer means `PENDING`, otherwise the question is `COMPLETED`. The item lifecycle status is independent.

V7 preserves V6 decision history by renaming the tables and columns. Existing `DECISION` items become `QUESTION_ANSWER` items classified as `DECISION`. Duplicate option names within a version must be resolved before V7 can succeed.

## 7. Tags

### `tag`

Stores reusable tags.

| Column | Type | Constraints | Purpose |
|---|---|---|---|
| `id` | UUID | PK | Unique tag identifier |
| `name` | VARCHAR | NOT NULL, UNIQUE | Tag name |

### `knowledge_tag`

Many-to-many relationship between knowledge items and tags.

| Column | Type | Constraints | Purpose |
|---|---|---|---|
| `knowledge_item_id` | UUID | FK, NOT NULL | Knowledge item |
| `tag_id` | UUID | FK, NOT NULL | Tag |

The combination of `(knowledge_item_id, tag_id)` is the primary key, preventing duplicate tag assignments.

## 8. Flexible Attributes

### `knowledge_attributes`

Stores flexible, type-independent attributes using PostgreSQL JSONB.

| Column | Type | Constraints | Purpose |
|---|---|---|---|
| `knowledge_item_id` | UUID | PK, FK | Parent knowledge item |
| `attributes` | JSONB | NOT NULL, DEFAULT `{}` | Flexible attributes |

Example:

```json
{
  "source": "personal",
  "language": "en",
  "importance": "high"
}
```

JSONB allows attributes to evolve without requiring a schema migration for every new optional property.

A GIN index is used for efficient JSONB queries.

## 9. Search

### `knowledge_search`

Stores the derived PostgreSQL full-text search representation.

| Column | Type | Constraints | Purpose |
|---|---|---|---|
| `knowledge_item_id` | UUID | PK, FK | Parent knowledge item |
| `search_vector` | TSVECTOR | NOT NULL | PostgreSQL full-text search representation |

The search vector is derived from type-specific version data.

Example flow:

```text
note_version.title + note_version.content
          │
          ▼
   text processing
          │
          ▼
knowledge_search.search_vector
```

A GIN index supports efficient full-text search.

## 10. Audit

### `audit_log`

Records changes to entities for traceability.

| Column | Type | Constraints | Purpose |
|---|---|---|---|
| `id` | UUID | PK | Audit event identifier |
| `entity_type` | VARCHAR | NOT NULL | Type of affected entity |
| `entity_id` | UUID | NOT NULL | ID of affected entity |
| `action` | VARCHAR | NOT NULL | Action performed |
| `before_state` | JSONB | | State before change |
| `after_state` | JSONB | | State after change |
| `created_at` | TIMESTAMPTZ | NOT NULL | Time of audit event |

`entity_id` is intentionally not a database foreign key because the audit log can record changes to different entity types.

## 11. Transactional Outbox

### `outbox_event`

Stores events that must be published asynchronously.

| Column | Type | Constraints | Purpose |
|---|---|---|---|
| `id` | UUID | PK | Event identifier |
| `event_type` | VARCHAR | NOT NULL | Event type |
| `payload` | JSONB | NOT NULL | Event payload |
| `status` | VARCHAR | NOT NULL | Publishing/processing status |
| `created_at` | TIMESTAMPTZ | NOT NULL | Event creation time |

The outbox avoids the database/event dual-write problem.

Example:

```text
BEGIN TRANSACTION

insert knowledge_item
insert knowledge_version
insert note_version
insert outbox_event

COMMIT
```

The publisher reads committed, pending events and sends them to the Kafka-compatible broker (Redpanda locally). It marks an event as published only after the broker acknowledges it.

An index exists on:

```text
(status, created_at)
```

to efficiently locate pending events in creation order.

## 12. Referential Integrity

Each version should have exactly one matching type-specific row. Each shared primary key enforces at most one row per version in its own table. The application must enforce presence, type and exclusivity across tables.

Owned records use `ON DELETE CASCADE`. V6 moves V5 note bodies into `note_version` and recalculates the version hashes. It stops if legacy decision or document data, non-note versions or missing note titles require a separate backfill.

## 13. Indexes

Current indexes:

```sql
CREATE INDEX idx_knowledge_item_type_status
    ON knowledge_item (type, status);

CREATE INDEX idx_knowledge_version_latest
    ON knowledge_version (knowledge_item_id, version_number DESC);

CREATE INDEX idx_knowledge_tag_tag
    ON knowledge_tag (tag_id);

CREATE INDEX idx_knowledge_attributes_gin
    ON knowledge_attributes USING GIN (attributes);

CREATE INDEX idx_knowledge_search_gin
    ON knowledge_search USING GIN (search_vector);

CREATE INDEX idx_outbox_event_status_created
    ON outbox_event (status, created_at);
```

The primary key of `knowledge_tag` is `(knowledge_item_id, tag_id)`, so it already provides an index beginning with `knowledge_item_id`. A separate index for that column is unnecessary.

## 14. Entity Relationship Overview

Each branch represents a foreign key from the child table to its parent. The range shows how many child rows the database allows per parent.

```text
knowledge_item
    ├── knowledge_version      (0..*)
    │   ├── note_version       (0..1)
    │   ├── document_version   (0..1)
    │   │   └── document_text  (0..1)
    │   └── question_version   (0..1)
    │       └── question_version_options (0..*)
    ├── knowledge_attributes   (0..1)
    ├── knowledge_search       (0..1)
    └── knowledge_tag          (0..*)

tag
    └── knowledge_tag          (0..*)
```

`knowledge_tag` appears under both parents because each assignment references one item and one tag.

The following tables are independent of the foreign-key tree.

- `idempotency_record` stores the original response and request hash by operation and key.
- `audit_log` identifies the affected entity through `entity_type` and `entity_id`.
- `outbox_event` stores an event type and payload without a direct reference constraint.

## 15. Design Philosophy

The schema follows these principles:

1. **Stable identity** — `knowledge_item` represents the identity of a knowledge object.
2. **Versioned content** — changes to content create new `knowledge_version` records.
3. **Type-specific separation** — notes, documents, and questions can have different structures without making the core table excessively wide.
4. **Flexible metadata** — JSONB provides room for attributes that do not justify dedicated columns.
5. **Derived search data** — search indexes are separated from source content.
6. **Auditability** — important changes can be represented in `audit_log`.
7. **Reliable asynchronous processing** — `outbox_event` supports transactional event publishing.
8. **Referential integrity** — foreign keys and cascading deletes prevent orphaned dependent records.
9. **Explicit database behavior** — PostgreSQL features such as JSONB, GIN indexes, UUIDs, and full-text search are used intentionally.
10. **AI-ready foundation** — the schema leaves room for future embeddings, semantic search, RAG, and local LLM processing without making AI concerns part of the core V1 model.

## 16. Tables after V7

Application tables:

1. `knowledge_item`
2. `knowledge_version`
3. `note_version`
4. `document_version`
5. `document_text`
6. `question_version`
7. `question_version_options`
8. `tag`
9. `knowledge_tag`
10. `knowledge_attributes`
11. `knowledge_search`
12. `audit_log`
13. `outbox_event`
14. `idempotency_record`

Flyway also creates:

```text
flyway_schema_history
```

This table is managed by Flyway and is not part of the SecondBrain domain model.
