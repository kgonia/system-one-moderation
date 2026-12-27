# ADR-004: Bounded In-Memory Caffeine Context Buffer Behind a Pluggable Port

**Status:** Accepted
**Date:** 2026-12-27
**Requirements:** NFR-004, NFR-005, NFR-011, NFR-012

## Context

`NFR-005` prohibits persisting unflagged messages to PostgreSQL or application logs, and `NFR-004` requires strict `guild_id` isolation. `NFR-011` requires bounding `Context Buffer` memory with a configurable global ceiling (default 32 MB), per-message excerpt truncation (default 500 characters), a maximum of 5 messages per channel, and idle-channel TTL eviction (default 15 minutes) to prevent out-of-memory failures under multi-guild load. `NFR-012` requires the buffer to sit behind a pluggable port so a distributed volatile store can replace it without domain changes.

## Decision

Implement `ContextBufferPort` in v1.0 in `org.systemonemoderation.adapter.cache` using a bounded in-memory Caffeine cache keyed by `(guild_id, channel_id)`. Store only lightweight immutable excerpt records (never raw JDA `Message` objects) with configurable maximum weight, character truncation, per-channel ring size, and TTL eviction.

## Consequences

- Delivers zero-millisecond local reads, requires no additional Redis container in self-hosted Docker Compose deployments, guarantees clean messages never touch disk (`NFR-005`), and aligns naturally with Discord Gateway sharding (`(guild_id >> 22) % num_shards`), which routes every event of a Guild to the same shard.
- Buffered context is cleared on container restarts, and decoupling Discord Gateway listeners from stateless worker pods in a future distributed deployment will require adding a volatile Redis adapter (with RDB/AOF persistence disabled) implementing `ContextBufferPort`.
- **Alternatives considered:** Shared Redis from v1.0 (survives container restarts and supports stateless workers, but adds an extra container, network round-trips, and persistence-disabling operational overhead for self-hosted deployments).
