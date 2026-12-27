# Stack

**For the agent:** read before writing code. This file is the AI Unified Process record of the technical layers,
independent of how the team documents its architecture. The Layers table says which layer skill builds and tests
each technical layer: `/use-case-implement` runs the Skill column bottom-up, `/use-case-test` runs the Test skill
column from the integration layer up, and `/use-case-coverage` searches for the markers in the last table.

**Last updated:** 2026-12-27

## Layers

| Layer       | Technology | Skill | Test skill | Location |
|-------------|------------|-------|------------|----------|
| Migration   | Flyway (`quarkus-flyway`), PostgreSQL 16+ | – | – | `src/main/resources/db/migration` |
| Persistence | jOOQ (`quarkus-jooq`), PostgreSQL 16+ | – | – | `org.systemonemoderation.adapter.persistence` |
| Client      | JDA (Java Discord API), Quarkus REST Client | – | – | `org.systemonemoderation.adapter.discord`, `org.systemonemoderation.adapter.ai` |
| Service     | Java 21+, Quarkus CDI, Quarkus Scheduler, Caffeine | – | – | `org.systemonemoderation.domain`, `org.systemonemoderation.application` |
| API         | – | – | – | – |
| UI          | – | – | – | – |
| E2E         | – | – | – | – |

**Integration layer:**

| Use case offered through | Tested in | Test skill |
|--------------------------|-----------|------------|
| Service                  | Service   | –          |

A layer the project does not have is marked `–` in every column. The project has no browser UI and no separate
user-facing REST API in v1.0 (only Quarkus SmallRye Health liveness and readiness probes for `NFR-010`), so every
use case enters through the Discord event/command adapters or scheduled jobs into the Service layer. Service-level
integration tests run in process via `@QuarkusTest` against a real PostgreSQL 16+ database (Quarkus Dev Services /
Testcontainers) with fakes for external system ports, exercising Migration, Persistence, and Service together;
Client adapters are tested separately against stubbed external HTTP/Discord contracts.

**Technology rationale (constraints and decisions):**
- `C-001` fixes Java 21+ on Quarkus (packaged for v1.0 as a JVM Docker image with a minimal `jlink` JRE, kept clean
  for future GraalVM/Mandrel native compilation per `NFR-008`).
- `C-002` fixes PostgreSQL 16+.
- `C-003` and `C-004` fix the Jev-compatible Decision Engine API (configurable URL) and optional OpenAI
  `omni-moderation-latest` Media Classifier.
- Flyway + jOOQ (compile-time type-safe SQL without dynamic reflection) and JDA + Quarkus REST Client were selected
  by the user in `/stack`.

## External systems

| System           | Contract | Location                                       |
|------------------|----------|------------------------------------------------|
| Discord          | –        | `org.systemonemoderation.adapter.discord`      |
| Decision Engine  | –        | `org.systemonemoderation.adapter.ai.decision`  |
| Media Classifier | –        | `org.systemonemoderation.adapter.ai.media`     |

The systems our system calls, by the name the use cases write on their `**Secondary Actors:**` line: the Client
layer builds an adapter for each one behind its outbound port (`–` while no local OpenAPI/AsyncAPI contract file is
stored under `docs/api/external/`).

## Module layout

Single-module Maven Quarkus project under root package `org.systemonemoderation`, organized by hexagonal packages:

- `org.systemonemoderation.domain` — domain models, value objects, confidence routing, escalation rules, and outbound port interfaces (`DecisionEnginePort`, `MediaClassifierPort`, `ContextBufferPort`, `DiscordModerationPort`, repository ports).
- `org.systemonemoderation.application` — Quarkus CDI application services, use-case orchestrators, concurrency limiters, and scheduled retention purge jobs.
- `org.systemonemoderation.adapter.persistence` — jOOQ repositories and mappers implementing persistence ports; Flyway SQL migrations in `src/main/resources/db/migration`.
- `org.systemonemoderation.adapter.cache` — bounded Caffeine `ContextBufferPort` implementation (pluggable for future volatile Redis per `NFR-012`).
- `org.systemonemoderation.adapter.discord` — JDA Gateway listeners (message create/update, slash commands, Moderation Log button interactions) and outbound Discord REST actions.
- `org.systemonemoderation.adapter.ai.decision` — Quarkus REST Client adapter for Jev-compatible System One endpoints (`C-003`).
- `org.systemonemoderation.adapter.ai.media` — optional Quarkus REST Client adapter for OpenAI `omni-moderation-latest` (`C-004`).
- `src/test/java/org/systemonemoderation` — unit tests and `@QuarkusTest` integration tests (PostgreSQL via Dev Services / Testcontainers and WireMock/fakes for external systems).

## Commands

| Purpose            | Command |
|--------------------|---------|
| Build              | `./mvnw package` |
| Unit tests         | `./mvnw test` |
| Integration tests  | `./mvnw verify` |
| End-to-end tests   | `–` |

## Markers

Each layer skill keeps its own rows here: on every run it checks that the rows for its layer match its marker
reference and corrects them. Do not edit the rows by hand; rerun the layer skill instead.

| Layer   | Skill | Kind | Marker to grep for |
|---------|-------|------|--------------------|
| All     | –     | Code | `// UC-XXX BR-YYY:` directly above the method, query condition, or validator that enforces the rule |
| Service | –     | Test | `@Tag("UC-XXX")` on `@QuarkusTest` integration test classes with `@DisplayName("UC-XXX ...")` per scenario/rule |
