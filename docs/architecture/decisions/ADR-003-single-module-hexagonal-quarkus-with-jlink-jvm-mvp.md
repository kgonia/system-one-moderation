# ADR-003: Single-Module Hexagonal Quarkus Layout with Minimal jlink JVM Packaging

**Status:** Accepted
**Date:** 2026-12-27
**Requirements:** C-001, NFR-007, NFR-008, NFR-009, NFR-012

## Context

`C-001` requires Java 21+ on Quarkus packaged for v1.0 as a JVM Docker image using a minimal `jlink` JRE. `NFR-007` requires the compressed MVP image to stay under 180 MB and idle memory under 300 MB RSS for a single-guild deployment. `NFR-008` requires keeping core domain and application modules free of dynamic reflection for future native compilation, while `NFR-009` and `NFR-012` require pluggable ports for `Decision Engine` and `Context Buffer`.

## Decision

Structure the project as a single-module Maven Quarkus application (`./mvnw`) under root package `org.systemonemoderation` with hexagonal package boundaries (`domain`, `application`, `adapter.*`). Package v1.0 as a Quarkus `fast-jar` running on a minimal `jlink` JRE container image while keeping `domain` and `application` packages free of dynamic reflection so a native image build can be added later without core rewrites.

## Consequences

- Keeps Quarkus Dev Mode and CI builds fast, avoids JDA native-image friction during MVP delivery, and eliminates multi-module Maven boilerplate while preserving clean port/adapter boundaries for future multi-guild SaaS growth.
- Package boundaries rely on developer discipline and architecture tests rather than separate Maven module compilation boundaries, and baseline JVM memory (~150-250 MB RSS) is higher than a GraalVM native binary (~30-50 MB RSS).
- **Alternatives considered:** Maven multi-module reactor (stronger compile-time isolation at higher boilerplate cost), Gradle Kotlin DSL, and GraalVM Native Image from MVP (smaller container and lower idle RAM, but slower CI builds and JDA reflection risk for a long-running WebSocket process).
