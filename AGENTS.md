# AGENTS.md

## Project

SecondBrain is a local-first personal knowledge system for storing,
versioning, and processing notes, documents, and decisions.

- Java 21, Spring Boot, Maven multi-module project.
- PostgreSQL 16, jOOQ, Flyway.
- Kafka-compatible messaging with Redpanda for local development.
- Docker Compose for local infrastructure.

## Working agreement

- Read `docs/architecture.md` and `docs/schema.md` when available.
- Inspect the actual source code, Maven configuration, and Flyway
  migrations before making assumptions.
- Distinguish documented architectural intent from implemented behavior.
- Report discrepancies that affect the task before resolving them.
- Present an implementation plan and obtain explicit user approval
  before making changes.
- Once the plan is approved, individual file edits within its scope
  do not require separate approval.
- Obtain approval before materially deviating from the approved plan.
- Preserve unrelated and uncommitted changes.

## Architecture and modules

- `knowledge-api` owns the REST API, transactional knowledge writes,
  database reads, and Flyway migrations.
- `indexer-worker` owns asynchronous processing, including indexing.
- Keep asynchronous processing outside the API request path.
- PostgreSQL is the source of truth. Search representations are derived.
- Use jOOQ for application persistence under Spring's transaction management.
- Do not introduce new modules, architectural patterns, infrastructure,
  or persistence technologies without explicit approval.

## Database and transactions

- `knowledge_item` represents stable knowledge identity.
- Append new `knowledge_version` rows for content changes.
  Never overwrite historical content.
- Preserve unique version numbers per knowledge item.
- Allocate version numbers safely under concurrent writes.
  Do not rely on an unprotected `MAX(version_number) + 1` calculation.
- Keep type-specific metadata separate from common knowledge data.
- Respect existing foreign keys, constraints, and deletion behavior.
- Commit related domain writes, applicable audit records, and outbox
  events in one database transaction. Roll back together on failure.
- Do not change the schema without explicit approval.
- Use Flyway for approved schema changes.
- Never modify migrations already applied to an environment.

## Events and idempotency

- Use the transactional outbox for asynchronous domain events.
- Insert `outbox_event` within the originating database transaction.
- Publish committed events asynchronously. Never publish directly
  to Kafka from the domain write transaction.
- Mark an event as published only after broker acknowledgement.
- Design for at-least-once delivery. Duplicate delivery is expected.
- Make consumers idempotent. Reprocessing an event must not duplicate
  business effects.
- Keep API request idempotency (`Idempotency-Key`) distinct from
  consumer idempotency.
- Do not invent event contracts, deduplication storage, retry policies,
  or publisher ownership without approval.

## Java conventions

- Follow existing package structure, naming, and formatting.
- Reuse established names for the same concept across modules. Use
  `requestHash` for idempotency and `contentHash` for versioned content.
  Use `request_hash` and `content_hash` in SQL.
- Use Java 21-compatible code and explicit imports.
- Prefer constructor injection and immutable dependencies.
- Keep methods focused and transaction boundaries explicit.
- Bind query values. Use generated table and field references in jOOQ.
- Regenerate jOOQ sources from Flyway migrations with
  `mvn -pl knowledge-api generate-sources` (requires Docker).
  Never edit generated sources directly.
- Do not introduce unnecessary abstractions or dependencies.

## Testing and verification

- Add or update tests for changed behavior.
- Cover success paths, validation failures, and relevant edge cases.
- Test database constraints, versioning, concurrent version allocation,
  and transaction rollback against PostgreSQL when changing persistence
  behavior.
- Test outbox atomicity, duplicate delivery, and consumer idempotency
  when changing event processing.
- Run `mvn test` from the repository root when applicable.
- Report failed, skipped, or unavailable verification honestly.
  A build with no executed tests does not verify behavior.

## Change control

- Keep changes focused on the approved implementation plan.
- Obtain explicit approval before architectural or schema changes.
- Never commit or push changes without explicit user approval.
