# Architecture

## 1. Overview

SecondBrain follows a modular, event-driven architecture with focus on:
- consistency
- traceability
- extensibility
- AI-readiness

## 2. High-Level Flow

### Write Path
1. The API receives a write request and starts a PostgreSQL transaction.
2. It writes the domain changes and corresponding `outbox_event` rows in that transaction.
3. The transaction commits or rolls back as a unit.
4. After commit, a publisher asynchronously sends the events to Kafka.


### Read Path
Client → API → PostgreSQL (+ search index later)

## 3. Key Patterns

### Transactional Outbox Pattern

The API records events in PostgreSQL without publishing to Kafka during the write transaction. The publisher marks an event as published only after the broker acknowledges it.

### Idempotency

- **API requests** use `Idempotency-Key` to prevent duplicate writes when clients retry.
- **Event consumers** must handle repeated deliveries of the same event without repeating business effects.

### Versioning
- Append-only via knowledge_version
- Full history preserved

## 4. Async Processing

Outbox → Publisher → Kafka (Redpanda) → Consumers

Delivery is **at least once**. If the publisher crashes after the broker accepts an event but before it records publication in PostgreSQL, a retry can deliver the same event again. Consumers must account for duplicates when indexing, parsing, or performing other work.

## 5. Scalability
- Stateless API
- Partition-based scaling
- DB as source of truth
