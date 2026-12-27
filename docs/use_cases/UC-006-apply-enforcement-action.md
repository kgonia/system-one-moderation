# Use Case: Apply Enforcement Action

## Overview

**Use Case ID:** UC-006  
**Use Case Name:** Apply Enforcement Action  
**Primary Actor:** Guild Moderator  
**Secondary Actors:** Discord, Guild Member  
**Goal:** Select and execute the progressive Enforcement Action for a confirmed Violation Record and notify the Guild Member with a deterministic templated message so repeat offenders face escalating measures transparently.  
**Trigger:** Invoked via `<<include>>` by `UC-002 Moderate Guild Message` (for High-confidence or deterministic violations outside Shadow Mode) or `UC-005 Review Moderation Flag` (when a Guild Moderator approves a pending flag).  
**Status:** Draft  

**Requirements:** [FR-012, FR-013, NFR-004](../requirements.md)

## Preconditions

- A Violation Record exists scoped to the Guild for a confirmed violation.
- Guild configuration and escalation ladder steps are initialized for the Guild.

## Main Success Scenario

1. System counts the Guild Member's non-expired `Enforced` Violation Records within the Guild's retention period (including the current confirmed violation) scoped strictly to the Guild (BR-001, BR-002).
2. System selects the matching Escalation Step from the Guild's configured escalation ladder based on that violation count (BR-002).
3. System executes the selected Enforcement Action through Discord — deleting the offending message when configured and applying `Warn`, `Delete`, `Timeout` (with the step's duration), `Kick`, or `Ban` to the Guild Member (BR-003).
4. When member notification is enabled on the Escalation Step, System formats a deterministic templated direct message identifying the triggered Moderation Rule or violation category and sends it to the Guild Member through Discord (BR-004).
5. System updates the Violation Record status to `Enforced`, stores the applied action type, and posts or updates the Moderation Log entry through Discord with a Pardon control when a Moderation Log channel is configured (`UC-002 BR-013`).

## Alternative Flows

### A1: Escalation Step Requires Manual Review

**Trigger:** Selected Escalation Step has action type `ManualReview` (step 2)  
**Flow:**

1. When the step enables message deletion, System deletes the offending message through Discord.
2. System updates the Violation Record status to `Enforced` with applied action `ManualReview` and posts an escalation notice to the Guild's Moderation Log through Discord when configured so a Guild Moderator can decide on kick or ban manually (`UC-002 BR-013`).
3. Use case ends.

### A2: Guild Member Has Direct Messages Disabled

**Trigger:** Discord rejects sending the templated direct message because the Guild Member disabled direct messages or blocked the bot (step 4)  
**Flow:**

1. System logs the undelivered notification without failing enforcement and records the delivery note in the Moderation Log entry when configured.
2. Use case continues at step 5.

### A3: Discord Missing Permissions or Target Already Absent

**Trigger:** Discord rejects message deletion or member enforcement because the message was already deleted, the Guild Member left the Guild, or the bot lacks role hierarchy permissions (step 3)  
**Flow:**

1. System logs the permission or missing-target failure without crashing, posts an alert in the Guild's Moderation Log when configured (`UC-002 BR-013`), and records the Violation Record status as `Enforced` with applied action `ManualReview` so a Guild Moderator can intervene.
2. Use case ends.

## Postconditions

### Success Postconditions

- The Violation Record is updated to status `Enforced` with a non-empty applied action matching the executed Escalation Step.
- The selected Enforcement Action is applied through Discord (or escalated to `ManualReview` in the Moderation Log).
- When notification is enabled and Discord permits delivery, the Guild Member receives a deterministic templated notice without generative AI text.

### Failure Postconditions

- No generative AI text is sent to any Guild Member.
- Violation Records and escalation counts belonging to any other Guild remain isolated and unaffected.
- Failed direct-message delivery never leaves an applied Enforcement Action unrecorded.

## Business Rules

### BR-001: Active Violation Count Window

Progressive escalation counts only Violation Records belonging to the same Guild and Guild Member whose status is `Enforced` and whose expiry timestamp has not yet passed (`Pardoned`, `PendingReview`, and `ShadowLogged` records are excluded).

### BR-002: Escalation Step Selection

System selects the configured Escalation Step for the Guild with the highest violation count threshold less than or equal to the Guild Member's active violation count (including the current violation). If no step has threshold 1, System falls back to `Warn` with message deletion.

### BR-003: Deterministic Enforcement Execution

Enforcement Actions are executed strictly according to the selected Escalation Step (`Warn`, `Delete`, `Timeout` with the step's configured minutes, `Kick`, `Ban`, or `ManualReview`) and its message-deletion flag.

### BR-004: Deterministic Templated Notifications

Member direct-message notifications are rendered exclusively from the triggered Moderation Rule's configured notification template or from the built-in static template mapped to the violation category — never generated by a generative language model.
