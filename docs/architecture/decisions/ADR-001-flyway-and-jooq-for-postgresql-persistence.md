# ADR-001: Use Flyway and jOOQ for PostgreSQL Persistence

**Status:** Accepted
**Date:** 2026-12-27
**Requirements:** C-002, NFR-004, NFR-008

## Context

`C-002` requires storing all persistent guild configurations, Moderation Rules, Guild Exceptions, and Violation Records in PostgreSQL 16+. `NFR-004` requires 100% `guild_id` scoping across all guild queries with zero cross-guild data access. `NFR-008` requires avoiding dynamic reflection in core domain and application modules so that a future GraalVM/Mandrel native image build needs no domain rewrites.

## Decision

Use Flyway (`quarkus-flyway`) for versioned SQL schema migrations under `src/main/resources/db/migration` and jOOQ (`quarkus-jooq`) for compile-time type-safe SQL data access in `org.systemonemoderation.adapter.persistence`.

## Consequences

- Explicit, type-safe SQL makes `guild_id` scoping easy to verify in code reviews and tests and eliminates runtime ORM reflection overhead.
- Schema changes require maintaining Flyway SQL migrations and regenerating jOOQ classes during the build.
- **Alternatives considered:** Hibernate ORM with Panache (higher ORM abstraction and build-time/runtime metadata overhead) and plain JDBC with Agroal (manual SQL and row mapping without compile-time query verification).
