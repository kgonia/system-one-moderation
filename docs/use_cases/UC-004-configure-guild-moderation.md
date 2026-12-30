# Use Case: Configure Guild Moderation

## Overview

**Use Case ID:** UC-004  
**Use Case Name:** Configure Guild Moderation  
**Primary Actor:** Guild Administrator  
**Secondary Actors:** Discord  
**Goal:** View or update a Guild's moderation settings — including Shadow Mode, Moderation Log channel, Confidence Zone thresholds, Local Filter limits, escalation ladder, global blocklist opt-in, Guild blocked domains, and retention period — so that moderation matches the Guild's policy.  
**Trigger:** Guild Administrator initiates a Guild configuration command in a Guild through Discord.  
**Status:** Draft  

**Requirements:** [FR-010, FR-016, FR-020, NFR-004](../requirements.md)

## Preconditions

- The bot is installed in the Guild and connected to Discord.
- Instance settings are configured and active.

## Main Success Scenario

1. Guild Administrator submits a configuration request for the Guild: to view current settings, to update Guild moderation settings (Shadow Mode, Moderation Log channel, Confidence Zone thresholds, Local Filter limits, per-Guild AI concurrency limit, global blocklist opt-in, or retention period), to configure an escalation ladder step, or to add or remove a Guild blocked domain.
2. System verifies through Discord that the requesting user holds Guild Administrator privileges in the Guild (`UC-001 BR-001`).
3. If the Guild has no stored configuration yet, System initializes a Guild configuration record and default escalation ladder from instance bootstrap defaults (BR-001).
4. System validates the requested setting values against allowed bounds and cross-attribute constraints — and when a Moderation Log channel is specified, verifies through Discord that the channel belongs to the Guild and resolves its display label using masked fallback if obfuscated (BR-002, BR-003, BR-004, BR-005, `UC-001 BR-006`).
5. System persists the updated Guild configuration, escalation step, or Guild blocked domain scoped exclusively to the Guild (`UC-001 BR-003`).
6. System sends a confirmation message through Discord summarizing the updated Guild settings.

## Alternative Flows

### A1: Requesting User Lacks Privileges

**Trigger:** Requesting user does not hold Guild Administrator privileges in the Guild (step 2)  
**Flow:**

1. System rejects the request and sends an authorization error message through Discord.
2. Use case ends.

### A2: View Current Guild Configuration

**Trigger:** Guild Administrator requested to view the current Guild moderation configuration (step 4)  
**Flow:**

1. System loads the Guild configuration, escalation ladder steps, and Guild blocked domains scoped to the Guild (`UC-001 BR-003`).
2. When a Moderation Log channel is configured, System resolves its display label through Discord, applying the masked fallback label when Discord obfuscates or withholds private channel metadata (`UC-001 BR-006`).
3. System sends the formatted configuration summary to the Guild Administrator through Discord.
4. Use case ends.

### A3: Invalid Configuration Value or Constraint Violation

**Trigger:** Submitted threshold, Local Filter limit, concurrency limit, retention period, escalation step parameter, or domain format violates validation bounds or cross-attribute rules (step 4)  
**Flow:**

1. System rejects the update and sends a descriptive validation error message through Discord without altering stored configuration (BR-002, BR-003, BR-004).
2. Use case ends.

### A4: Invalid Moderation Log Channel

**Trigger:** Specified Moderation Log channel does not belong to the Guild or is not a text-capable channel, excluding private channels with Discord-obfuscated metadata under `UC-001 BR-006` (step 4)  
**Flow:**

1. System rejects the channel update and informs the Guild Administrator through Discord that a valid Guild text channel is required.
2. Use case ends.

### A5: Duplicate or Missing Guild Blocked Domain

**Trigger:** Guild Administrator attempts to add a domain already present in the Guild's blocklist or remove a domain not present in the Guild's blocklist (step 4)  
**Flow:**

1. System informs the Guild Administrator through Discord that the domain is already blocked or was not found in the Guild blocklist (BR-005).
2. Use case ends.

### A6: Discord Verification Failure

**Trigger:** Discord returns an error or rate-limit rejection while verifying privileges or resolving channel metadata (step 2 or step 4)  
**Flow:**

1. System aborts without modifying stored configuration, logs the failure, and sends a temporary-error notice if Discord accepts a reply.
2. Use case ends.

### A7: Confirmation Delivery Failure After Persistence

**Trigger:** Discord returns an error or rate-limit rejection while delivering the confirmation reply after configuration persistence (step 6)  
**Flow:**

1. System retains the committed Guild configuration change and logs the confirmation delivery failure so the Guild Administrator can view the current configuration or safely retry the command.
2. Use case ends.

## Postconditions

### Success Postconditions

- Guild configuration exists in persistent storage scoped to the Guild (bootstrapped from defaults if previously absent).
- Any requested update to Shadow Mode, Moderation Log channel, Confidence Zone thresholds, Local Filter limits, escalation steps, global blocklist opt-in, Guild blocked domains, or retention period is persisted and confirmed to the Guild Administrator.

### Failure Postconditions

- When authorization, validation, or Discord verification fails before persistence, existing Guild configuration, escalation steps, and Guild blocked domains remain unchanged.
- Configuration belonging to any other Guild remains isolated and unaffected.

## Business Rules

### BR-001: Lazy Guild Bootstrap Initialization

When a Guild interacts with the system for the first time without a stored configuration, System initializes the Guild with bootstrap defaults: Shadow Mode enabled, global blocklist enabled, High Confidence Zone threshold 0.92, Uncertain Confidence Zone threshold 0.55, per-Guild AI concurrency 5, flood limit 5 messages per 10 seconds, maximum 5 mentions per message, retention period 30 days, and the default 4-step escalation ladder (1st: Warn + Delete; 2nd: 10-minute Timeout + Delete; 3rd: 1-hour Timeout + Delete; 4th+: ManualReview).

### BR-002: Threshold and Limit Bounds

The Uncertain Confidence Zone threshold must be strictly less than the High Confidence Zone threshold, with both between 0.0000 and 1.0000 inclusive. Per-Guild AI concurrency must be between 1 and 50, flood message limit between 1 and 100, flood window between 1 and 300 seconds, maximum mentions between 1 and 100, and retention period between 1 and 365 days.

### BR-003: Escalation Step Integrity

Each escalation step must have a unique violation count threshold between 1 and 100 within the Guild and an action type of `Warn`, `Delete`, `Timeout`, `Kick`, `Ban`, or `ManualReview`. Timeout duration must be between 1 and 40,320 minutes when action type is `Timeout` and omitted for all other action types.

### BR-004: Shadow Mode Toggle

Enabling or disabling Shadow Mode applies immediately to subsequent moderation evaluations in the Guild across both Local Filter and AI paths without modifying historical Violation Records.

### BR-005: Normalized Guild Blocked Domains

Guild blocked domains are normalized to lowercase hostnames of at most 255 characters and must be unique within the Guild.
