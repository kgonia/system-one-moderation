# System One Moderation — Vision

## Problem Statement

Discord communities need accurate, context-aware moderation that enforces their own written rules without the high latency, unpredictable formatting, prompt-injection exposure, and high operating costs of generative AI models. Built-in keyword filters miss sarcasm, context, and subtle policy breaches, while commercial AI moderation bots either lock guilds into rigid safety labels or impose restrictive per-message quotas.

## Product Vision

**System One Moderation** is an open-source (AGPL-3.0), self-hosted Discord moderation bot built on Java and Quarkus that pairs deterministic local filtering with **System One decision models** (using the Jev API format as its primary text engine) and optional image moderation (`omni-moderation-latest`).

The guiding architectural principle is: **the decision model issues calibrated semantic judgments (`Choice`, `Score`, `Noul`), while deterministic application code makes and enforces every moderation decision.**

## Target Release Strategy

- **v1.0 (Open-Source Self-Hosted MVP):** Designed for immediate self-hosted deployment via Docker Compose with PostgreSQL and bring-your-own API keys (BYOK), managed through Discord slash commands (`/mod ...`) with optional environment/file bootstrap defaults.
- **SaaS-Ready Architecture (Future Option B):** From day one, all persistent data and configuration are scoped by `guild_id` in PostgreSQL, AI providers sit behind a pluggable `DecisionEngine` interface, and per-guild concurrency caps isolate noisy communities — enabling a future multi-guild hosted offering (web dashboard, billing, sharding) without rewriting the core domain.

## Core Moderation Pipeline (v1.0)

1. **Layer 0 — Local Filter (0 ms, $0):** Deterministic exemptions (trusted roles, excluded channels, bots), anti-flood rate limiting, excessive-mention checks, phishing domain blocklists, per-guild concurrency throttling, and deterministic author/message metadata extraction.
2. **Layer 1 — Context Buffer:** Bounded, in-memory sliding window (default 5 messages per channel, truncated to 500 characters, 15-minute TTL, 32 MB global memory cap, keyed by `(guild_id, channel_id)` behind a pluggable port ready for volatile Redis in distributed deployments) holding recent channel messages, replied-to messages, and channel/author metadata, plus re-evaluation of edited messages (`MessageUpdate`) and defensive handling of Discord obfuscated private channels. Clean messages are never persisted to disk.
3. **Layer 2 — Parallel AI Evaluation:**
   - **Text (Primary — System One / Jev format):** Single parallel request evaluating built-in violation types, severity score, phishing/scam, sarcasm/joke context, prompt-injection detection, and guild-specific natural-language Moderation Rules against a configurable Jev-compatible endpoint URL (defaulting to `jev-1.16.0`).
   - **Media (Optional):** When `OPENAI_API_KEY` is provided, image attachments and animated GIF preview frames are evaluated in parallel via OpenAI `omni-moderation-latest`. Without that key, the bot operates cleanly in text-only mode.
4. **Layer 3 — Confidence Routing & Human-in-the-Loop:**
   - **High Confidence Zone:** Automatic Enforcement Action (progressive escalation ladder with deterministic templated direct-message notices) logged to the Moderation Log.
   - **Uncertain Confidence Zone:** Silent flag in the Moderation Log with interactive **Approve** and **Pardon** buttons.
   - **Low Confidence Zone:** No action.
   - **Shadow Mode:** Per-guild observation mode logging proposed decisions without deleting messages or penalizing members.
   - **Pardon Exception Memory:** Moderator-approved false positives can be saved as capped Guild Exceptions so the Decision Engine learns local humor and slang without training models on Discord data.
   - **Fail-Open Degradation:** On AI provider errors or HTTP 429 rate limits, the bot logs the incident, keeps Layer 0 active, and allows messages through without blocking chat.

## Technical & Compliance Direction

- **Stack:** Java 21+, Quarkus, PostgreSQL 16+. Written cleanly to stay ready for GraalVM/Mandrel native compilation (avoiding dynamic reflection in core domain code), while shipping v1.0 as a JVM Docker image using a minimal `jlink` JRE.
- **Privacy & Compliance:** Adherence to Discord Developer Policy Rule 21 (no model training on Discord message data; TypeSafe Zero Data Retention required for TypeSafe Cloud deployments), GDPR data minimization (RAM-only clean messages, automatic 30-day default purge of Violation Records configurable per guild), and readiness for Discord's 10,000-user Message Content Intent review and 100-guild App Verification thresholds.

## Explicitly Out of Scope for v1.0

- Hosted SaaS web dashboard, Discord OAuth2 web portal, and subscription billing (Discord Premium Apps / Paddle).
- Additional decision provider adapters beyond the Jev-compatible endpoint (e.g., OpenAI Decisions API, Baseten `groundhog-1`) — prepared via the `DecisionEngine` interface for v1.1+.
- Multi-process Gateway sharding (>2,500 guilds).
- Audio or video attachment moderation.
