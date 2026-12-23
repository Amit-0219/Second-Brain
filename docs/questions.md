# Questions and answers

Send JSON with `Content-Type: application/json`. POST and PUT require an `Idempotency-Key` header containing a UUID. Generate a fresh key for each intended write and reuse it for retries.

| Method | Path | Result |
|---|---|---|
| POST | `/questions` | 201 with version 1 |
| GET | `/questions/{id}` | 200 with the latest snapshot |
| PUT | `/questions/{id}` | 200 with the resulting snapshot |
| GET | `/questions/{id}/versions` | 200 with summaries in descending version order |
| GET | `/questions/{id}/versions/{version}` | 200 with the selected snapshot |

## Create a pending question

```json
{
  "question": "Which database should I use?",
  "classification": "DECISION",
  "tags": ["database", "secondbrain"],
  "options": [{"optionText": "PostgreSQL"}, {"optionText": "SQLite"}]
}
```

Only the question is required. A missing or null answer means `PENDING`. A non-blank answer means `COMPLETED`. Options are optional. Each option needs a unique, non-blank `optionText`. When options are present, the answer must match one of those texts exactly. The API accepts `name` for backward compatibility and returns `optionText`. Each option can include advantages, disadvantages and a rejection reason.

## Answer or revise a question

Use PUT with the ID from POST and the latest version as `expectedVersion`.

```json
{
  "expectedVersion": 1,
  "question": "Which database should I use?",
  "answer": "PostgreSQL",
  "classification": "DECISION",
  "tags": ["database", "secondbrain"],
  "rationale": "I need concurrent writers.",
  "options": [
    {"optionText": "PostgreSQL", "advantages": "Concurrent writes"},
    {"optionText": "SQLite", "rejectionReason": "Only one writer at a time"}
  ]
}
```

**PUT replaces the full question.** Send all content, classification and tags you want to keep. Omitting the answer returns the question to pending. Option order is ignored.

Classification and tags belong to the item. Omitting classification clears it, just like `"classification": null`. Omitting tags, sending null or sending an empty array removes all tags. Allowed classifications are `FACT`, `PREFERENCE` and `DECISION`. Tag strings are stored as supplied, with exact duplicates removed.

Historical reads return the selected content with current item metadata. The full response has `createdAt` for the item and `versionCreatedAt` for the content revision. Summary timestamps refer to the revision.

## Conflicts and retries

Invalid input returns 400. A missing question or version returns 404. A stale content version or a key reused with different input returns 409. A matching retry returns the original response. Keys are scoped to create or update.

An edit to content creates a version. An edit to metadata alone keeps the version and records a metadata change. Concurrent metadata edits run in sequence. The last successful PUT replaces all metadata, even when the content version stays the same. A request that changes nothing creates no version, audit row or outbox event.
