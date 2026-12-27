# Open Questions

Questions about the specification that the specification does not answer yet. A question is `Resolved` only when
the answer is in the specification itself; **Resolved in** names where. Resolved and withdrawn questions stay as
history.

## OQ-001: Which open-source license should System One Moderation use?

**Element:** C-005  
**Raised by:** /requirements, 2026-12-27  
**Blocking:** No  
**Status:** Resolved  
**Assumed:** Apache-2.0 (permissive license with explicit patent grant, compatible with future open-core or SaaS offerings).  

C-005 specifies open-source BYOK distribution without fixing a specific OSI license. Options include (a) Apache-2.0, (b) MIT, or (c) AGPL-3.0 to discourage third-party hosted clones.

**Answer:** GNU Affero General Public License v3.0 (AGPL-3.0), requiring publication of modifications including network/hosted usage.  
**Answered by:** User, 2026-12-27  
**Resolved in:** C-005  

## OQ-002: What message count and TTL should bound the in-memory Context Buffer?

**Element:** FR-003  
**Raised by:** /requirements, 2026-12-27  
**Blocking:** No  
**Status:** Resolved  
**Assumed:** Last 5 messages per channel with a 15-minute TTL.  

FR-003 requires an in-memory Context Buffer of recent channel messages, and the vision mentions 3-5 messages without specifying a time-to-live. Confirming the exact default prevents oversized payloads or stale context in quiet channels.

**Answer:** Confirmed bounded Context Buffer defaults: max 5 messages per channel, truncated to 500 characters per message, 15-minute TTL, 32 MB configurable global memory ceiling, behind a pluggable Context Buffer port.  
**Answered by:** User, 2026-12-27  
**Resolved in:** FR-003, NFR-011, NFR-012  

## OQ-003: What maximum count and total character limit should cap Guild Exceptions per guild?

**Element:** FR-014  
**Raised by:** /requirements, 2026-12-27  
**Blocking:** No  
**Status:** Open  
**Assumed:** Maximum 20 active Guild Exceptions and 2,000 total characters per Guild.  

FR-014 requires capping Guild Exceptions to prevent unbounded Decision Engine token growth, but no exact numerical cap was specified yet.

## OQ-004: What maximum count and total character limit should cap custom Moderation Rules per guild?

**Element:** FR-015  
**Raised by:** /requirements, 2026-12-27  
**Blocking:** No  
**Status:** Open  
**Assumed:** Maximum 10 active Moderation Rules and 2,500 total characters per Guild.  

The vision notes that Moderation Rules account for over 70% of input tokens in Jev calls. Defining an explicit cap keeps per-message costs predictable and prevents context overflow.

## OQ-005: What default progressive escalation ladder should apply before a Guild Administrator customizes it?

**Element:** FR-012  
**Raised by:** /requirements, 2026-12-27  
**Blocking:** No  
**Status:** Open  
**Assumed:** 1st violation: templated DM warning + message deletion; 2nd: 10-minute timeout; 3rd: 1-hour timeout; 4th+: post to Moderation Log for manual kick/ban review.  

FR-012 requires a configurable escalation ladder per Guild, and a safe default is needed for newly onboarded guilds before customization.

## OQ-006: What maximum length should cap VIOLATION_RECORD.message_excerpt?

**Element:** Entity: VIOLATION_RECORD.message_excerpt  
**Raised by:** /entity-model, 2026-12-27  
**Blocking:** No  
**Status:** Open  
**Assumed:** Maximum 500 characters per Violation Record excerpt.  

FR-011 and C-007 require storing only moderation-necessary excerpts of flagged or enforced messages without specifying an exact maximum character length.

## OQ-007: What maximum allowed retention period should bound GUILD.retention_days?

**Element:** Entity: GUILD.retention_days  
**Raised by:** /entity-model, 2026-12-27  
**Blocking:** No  
**Status:** Open  
**Assumed:** Configurable between 1 and 365 days (default 30 days).  

FR-019 and C-007 define a configurable retention period with a 30-day default but do not specify the maximum permitted upper bound per Guild.

## OQ-008: What maximum length should cap an individual GUILD_EXCEPTION.example_text?

**Element:** Entity: GUILD_EXCEPTION.example_text  
**Raised by:** /entity-model, 2026-12-27  
**Blocking:** No  
**Status:** Open  
**Assumed:** Maximum 300 characters per anonymized Guild Exception example.  

FR-014 requires capping Guild Exceptions to prevent unbounded token growth; a 300-character limit per example keeps individual entries concise within the per-guild character budget.

## OQ-009: What maximum number of active Exemptions should be permitted per Guild?

**Element:** UC-001 BR-005  
**Raised by:** /use-case-spec, 2026-12-27  
**Blocking:** No  
**Status:** Open  
**Assumed:** Maximum 100 active Exemptions per Guild.  

FR-001 allows configuring role, channel, and bot Exemptions per Guild without specifying an upper limit. A cap of 100 active Exemptions prevents abuse and keeps Discord exemption listings bounded.

## OQ-010: How should a Guild Administrator identify an Exemption when removing it?

**Element:** UC-001 A3  
**Raised by:** /use-case-spec, 2026-12-27  
**Blocking:** No  
**Status:** Open  
**Assumed:** By target type (`Role`, `Channel`, or `Bot`) and target identifier, matching Discord mention/selector UX and the natural unique key of `EXEMPTION`.  

FR-001 does not specify whether removing an Exemption identifies the entry by its natural key (`target_type`, `target_id`) or by an internal numeric identifier (`EXEMPTION.id`).

## OQ-011: How should System route messages when the Decision Engine prompt-injection check triggers?

**Element:** UC-002 BR-009  
**Raised by:** /use-case-spec, 2026-12-27  
**Blocking:** No  
**Status:** Open  
**Assumed:** When the dedicated `Noul` prompt-injection check reaches at least the Guild's Uncertain Confidence Zone threshold, force at least the Uncertain Confidence Zone (`PendingReview` in Moderation Log, or `ShadowLogged` in Shadow Mode) rather than automatic enforcement, unless another check independently reaches the High Confidence Zone.  

FR-006 requires a dedicated prompt-injection check in every Decision Engine evaluation without fixing whether a positive signal triggers automatic enforcement or human review. Forcing Uncertain routing prevents both silent bypass of moderation and false-positive auto-bans on technical discussions about prompts.




