# SecondBrain

SecondBrain is a local-first personal knowledge system designed to store, version, and reason over notes, documents, and decisions.

## 🚀 Tech Stack

- Java 21
- Spring Boot
- PostgreSQL 16
- Kafka-compatible broker (Redpanda)
- Flyway (DB migrations)
- Docker (local infra)

---

## 🧠 Core Features (Planned)

- Versioned notes (append-only model)
- Decision tracking with rationale
- Document ingestion + text extraction
- Tagging and flexible attributes
- Full-text search (Postgres)
- Async processing via event-driven architecture
- AI-ready architecture (RAG-ready)

---

## 🏗️ Architecture Overview

- **Write Path**: API → Transaction → DB → Outbox → Kafka
- **Read Path**: PostgreSQL (primary) + search index (derived)
- **Async Processing**: Outbox → Kafka → Worker

---

## 📦 Modules

- `knowledge-api` → REST API service
- `indexer-worker` → async processing (planned)

---

## 🗄️ Database

- Managed via Flyway migrations
- Version-controlled schema
- PostgreSQL as source of truth

---

## ⚙️ Local Setup

### Start infra

```bash
cd docker
docker compose up -d