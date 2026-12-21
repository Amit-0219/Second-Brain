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
| `type` | VARCHAR(20) | NOT NULL | Item type, e.g. NOTE, DOCUMENT, DECISION |
| `status` | VARCHAR(20) | NOT NULL | Lifecycle status |
| `created_at` | TIMESTAMPTZ | NOT NULL | Time the knowledge item was created |
| `created_by` | VARCHAR | | Creator/source identifier |

`knowledge_item` contains information common to all knowledge types. Type-specific information is stored in separate tables and references `knowledge_item.id`.

## 3. Versioned Content

### `knowledge_version`

Stores the actual versioned content of a knowledge item.

| Column | Type | Constraints | Purpose |
|---|---|---|---|
| `id` | UUID | PK | Unique version identifier |
| `knowledge_item_id` | UUID | FK, NOT NULL | Parent knowledge item |
| `version_number` | INT | NOT NULL | Version sequence |
| `content` | TEXT | NOT NULL | Content for this version |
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

## 4. Note Version Metadata

### `note_version_metadata`

Each note version pairs its content with the title at the time of the edit. A change to either field creates a new version. An unchanged update creates no version, audit entry or outbox event.

| Column | Type | Constraints | Purpose |
|---|---|---|---|
| `knowledge_version_id` | UUID | PK, FK | Parent knowledge version |
| `title` | VARCHAR | NOT NULL | Title for this version |

The shared key permits at most one title per version. The API inserts both rows in the same transaction. V5 replaces `note_metadata` only when there are no existing notes or titles.

## 5. Documents

Documents have both descriptive metadata and extracted text.

### `document_metadata`

| Column | Type | Constraints | Purpose |
|---|---|---|---|
| `knowledge_item_id` | UUID | PK, FK | Parent knowledge item |
| `filename` | VARCHAR | NOT NULL | Original/user-facing filename |
| `mime_type` | VARCHAR | NOT NULL | MIME type of the document |
| `storage_path` | VARCHAR | NOT NULL | System location of the stored file |

`filename` is the user-facing document name, while `storage_path` is the system-facing storage location. They can change independently.

### `document_text`

Stores text extracted from a document.

| Column | Type | Constraints | Purpose |
|---|---|---|---|
| `knowledge_item_id` | UUID | PK, FK | Parent knowledge item |
| `extracted_text` | TEXT | | Text extracted from the document |

Extracted text is kept separate from metadata because it is content/derived content rather than descriptive metadata.

## 6. Decisions

### `decision_metadata`

Stores the primary information about a decision.

| Column | Type | Constraints | Purpose |
|---|---|---|---|
| `knowledge_item_id` | UUID | PK, FK | Parent knowledge item |
| `problem_statement` | TEXT | NOT NULL | Problem being solved |
| `chosen_option` | TEXT | NOT NULL | Selected option |
| `rationale_text` | TEXT | | Reasoning behind the choice |

The rationale is kept in `decision_metadata` rather than a separate table because it does not have an independent identity or lifecycle.

### `decision_options`

Stores the alternatives considered for a decision.

| Column | Type | Constraints | Purpose |
|---|---|---|---|
| `id` | UUID | PK | Unique option identifier |
| `knowledge_item_id` | UUID | FK, NOT NULL | Parent decision |
| `option_text` | TEXT | NOT NULL | Alternative considered |

One decision can have multiple options.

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

This is a derived representation, not the source of truth. Original content remains in `knowledge_version`.

Example flow:

```text
knowledge_version.content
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

Document and decision metadata reference the item. Note titles reference the version.

In the following tables, `knowledge_item_id` is also the primary key. Each table permits zero or one row per item. Any requirement for metadata to exist or match the item type is a domain rule beyond these constraints.

```text
knowledge_item
      │
      ├── document_metadata
      ├── document_text
      ├── decision_metadata
      ├── knowledge_attributes
      └── knowledge_search
```

`decision_options` is one-to-many, so it has its own `id`:

```text
knowledge_item
      │
      └── decision_options
             ├── option 1
             ├── option 2
             └── option 3
```

Child records use `ON DELETE CASCADE` where the child is owned by the knowledge item.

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
    │   └── note_version_metadata (0..1)
    ├── document_metadata      (0..1)
    ├── document_text          (0..1)
    ├── decision_metadata      (0..1)
    ├── decision_options       (0..*)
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
3. **Type-specific separation** — notes, documents, and decisions can have different structures without making the core table excessively wide.
4. **Flexible metadata** — JSONB provides room for attributes that do not justify dedicated columns.
5. **Derived search data** — search indexes are separated from source content.
6. **Auditability** — important changes can be represented in `audit_log`.
7. **Reliable asynchronous processing** — `outbox_event` supports transactional event publishing.
8. **Referential integrity** — foreign keys and cascading deletes prevent orphaned dependent records.
9. **Explicit database behavior** — PostgreSQL features such as JSONB, GIN indexes, UUIDs, and full-text search are used intentionally.
10. **AI-ready foundation** — the schema leaves room for future embeddings, semantic search, RAG, and local LLM processing without making AI concerns part of the core V1 model.

## 16. Tables after V5

Application tables:

1. `knowledge_item`
2. `knowledge_version`
3. `note_version_metadata`
4. `document_metadata`
5. `document_text`
6. `decision_metadata`
7. `decision_options`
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
