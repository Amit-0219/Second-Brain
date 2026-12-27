# SecondBrain

SecondBrain is a local-first personal knowledge system designed to store, version, and reason over notes, documents, and decisions.

## 🚀 Tech Stack

- Java 21
- Spring Boot
- PostgreSQL 16
- Kafka-compatible broker (Redpanda)
- Flyway (DB migrations)
- jOOQ for database queries and Spring for transaction management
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

### Build and generate jOOQ classes

Start Docker, use JDK 21 and run these commands from the repository root.

```bash
# Generate Java sources for IntelliJ after checkout or a schema change
mvn -pl knowledge-api generate-sources

# Or generate, compile, test and package both modules in one build
mvn clean verify
```

The API's Maven `generate-sources` phase runs `src/codegen/GenerateJooq.java`.
It applies the Flyway migrations to a disposable PostgreSQL 16 container
and generates Java classes for the tables used by the API. Docker is required
even for compilation with tests skipped. The local Compose database stays untouched.

Generated classes live under `knowledge-api/target/generated-sources/jooq`.
Reload the Maven project in IntelliJ if the generated imports are unresolved.
Change the schema through Flyway and extend the generator's table filter if
the API needs another table. Generated files stay out of Git.

### Start infra

```bash
cd docker
docker compose up -d
```

### Optional local pgAdmin

From the `docker` directory, add these settings to the ignored `.env` file before the first launch. Replace the placeholder with a unique password.

```dotenv
COMPOSE_PROFILES=pgadmin
PGADMIN_DEFAULT_PASSWORD=replace-with-a-unique-password
```

Run `docker compose up -d pgadmin` and open [pgAdmin](http://localhost:5050). Sign in with `secondbrain@example.com` and the password from `.env`. The named volume keeps the account between restarts. Changing the environment variable later does not reset the account password.

Expand **Servers → SecondBrain**. When prompted for the database password, use the PostgreSQL password from `docker-compose.yml`. Browse **Databases → secondbrain → Schemas → public → Tables** to inspect the applied schema.
