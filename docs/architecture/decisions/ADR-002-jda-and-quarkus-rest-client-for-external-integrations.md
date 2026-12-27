# ADR-002: Use JDA and Quarkus REST Client for External Integrations

**Status:** Accepted
**Date:** 2026-12-27
**Requirements:** C-001, C-003, C-004, C-009, NFR-009, NFR-010

## Context

`C-001` requires implementing the application in Java 21+ on Quarkus. `C-003` and `C-004` define outbound HTTP integrations with a configurable Jev-compatible System One endpoint and optional OpenAI `omni-moderation-latest` media classification. `C-009` requires respecting Discord global and per-route REST rate limits (50 requests per second global ceiling), `NFR-009` requires isolating `Decision Engine` providers behind a pluggable port, and `NFR-010` requires automatic Discord Gateway reconnection within 30 seconds.

## Decision

Use JDA (Java Discord API) in `org.systemonemoderation.adapter.discord` for Discord Gateway events, slash commands, Moderation Log button interactions, and rate-limited REST actions, and use Quarkus REST Client in `org.systemonemoderation.adapter.ai.decision` and `org.systemonemoderation.adapter.ai.media` behind outbound domain ports for `Decision Engine` and `Media Classifier`.

## Consequences

- Uses the most mature Java Discord library, gaining built-in REST rate-limit handling, slash-command/button support, automatic Gateway reconnection, and sharding readiness alongside Quarkus-native HTTP clients behind swappable ports.
- JDA has no official Quarkus extension, so enabling a future GraalVM/Mandrel native image build will require harvesting and maintaining native reflection and resource metadata (`reflect-config.json`, `resource-config.json`) via the GraalVM Tracing Agent.
- **Alternatives considered:** Discord4J (reactive Project Reactor API with a steeper learning curve and higher pipeline complexity).
