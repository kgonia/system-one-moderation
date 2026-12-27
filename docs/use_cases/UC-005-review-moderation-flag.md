# Use Case: Review Moderation Flag

## Overview

**Use Case ID:** UC-005  
**Use Case Name:** Review Moderation Flag  
**Primary Actor:** Guild Moderator  
**Secondary Actors:** Discord  
**Goal:** Confirm a pending Moderation Log flag by enforcing the violation or overturn a flagged or enforced decision with a Pardon so that borderline moderation outcomes reflect human judgment.  
**Trigger:** Guild Moderator selects the Approve or Pardon action on a Moderation Log entry in Discord.  
**Status:** Draft  

**Requirements:** [FR-011, NFR-004](../requirements.md)

## Preconditions

- The bot is installed in the Guild and connected to Discord.
- A Violation Record exists for the Guild with a corresponding Moderation Log entry.

## Main Success Scenario

1. Guild Moderator selects the Approve or Pardon control on a Moderation Log entry in the Guild through Discord.
2. System verifies through Discord that the requesting user holds Guild Moderator privileges in the Guild (BR-001).
3. System loads the Violation Record scoped to the Guild and confirms that the Violation Record is eligible for approval in status `PendingReview` (BR-002, BR-003).
4. System records the reviewing Guild Moderator's identifier and review timestamp on the Violation Record (BR-004).
5. System invokes `UC-006 Apply Enforcement Action` to enforce the confirmed Violation Record against the Guild Member.
6. System updates the Moderation Log entry through Discord to reflect the final `Enforced` outcome and reviewer identity.

## Alternative Flows

### A1: Requesting User Lacks Moderator Privileges

**Trigger:** Requesting user does not hold Guild Moderator privileges in the Guild (step 2)  
**Flow:**

1. System rejects the interaction and sends an authorization error notice through Discord.
2. Use case ends.

### A2: Pardon Violation Record

**Trigger:** Guild Moderator selected Pardon on a Violation Record in status `PendingReview` or `Enforced` (step 3)  
**Flow:**

1. System transitions the Violation Record status to `Pardoned` and stores the reviewing Guild Moderator's identifier and review timestamp (BR-003, BR-004).
2. If an active Discord timeout was applied by this Violation Record, System attempts to lift the timeout through Discord (ignoring failure if the timeout already expired or the Guild Member left).
3. System updates the Moderation Log entry through Discord to display the `Pardoned` status, reviewer identity, and an option to save an anonymized Guild Exception via `UC-007 Manage Guild Exceptions`.
4. Use case ends.

### A3: Violation Record Already Reviewed or Not Eligible

**Trigger:** Violation Record is already `Pardoned`, is `ShadowLogged`, is `Enforced` when Approve was selected, or has already been purged after retention expiry (step 3)  
**Flow:**

1. System informs the Guild Moderator through Discord that the entry can no longer be modified with the chosen action and refreshes the Moderation Log status display when present (BR-003).
2. Use case ends.

### A4: Discord Authorization Lookup Failed

**Trigger:** Discord returns an error or rate-limit rejection while verifying Guild Moderator privileges (step 2)  
**Flow:**

1. System aborts the review without altering the Violation Record, logs the failure, and sends a temporary-error notice if Discord accepts a reply.
2. Use case ends.

### A5: Moderation Log Update Failed After State Change

**Trigger:** Discord returns an error or rate-limit rejection while updating the Moderation Log entry (step 6)  
**Flow:**

1. System retains the committed enforcement and review audit state, logs the Moderation Log display failure, and does not duplicate the Enforcement Action.
2. Use case ends.

## Postconditions

### Success Postconditions

- For an Approve decision, the Violation Record transitions from `PendingReview` to `Enforced` with reviewer identifier and timestamp, and `UC-006 Apply Enforcement Action` is executed.
- For a Pardon decision, the Violation Record transitions to `Pardoned` with reviewer identifier and timestamp so it no longer counts toward the Guild Member's progressive escalation ladder.
- The Moderation Log entry reflects the reviewed decision when Discord accepts the update.

### Failure Postconditions

- When authorization fails or the Violation Record is ineligible, the Violation Record status remains unchanged and no Enforcement Action is executed.
- Violation Records belonging to any other Guild remain isolated and unaffected.

## Business Rules

### BR-001: Guild Moderator Authorization

Only a Discord user holding the `Moderate Members`, `Manage Server`, or `Administrator` permission in the target Guild may approve or pardon Moderation Log entries for that Guild.

### BR-002: Guild Scoping Isolation

Moderator review lookups and updates must resolve the Violation Record exclusively within the Guild where the Moderation Log interaction occurred (`UC-001 BR-003`).

### BR-003: Allowed Review State Transitions

Approve is valid only when the Violation Record status is `PendingReview`. Pardon is valid when the Violation Record status is `PendingReview` or `Enforced`. Records in status `Pardoned` or `ShadowLogged` cannot be approved or pardoned.

### BR-004: Complete Reviewer Audit Pair

Whenever a Violation Record is approved or pardoned, both the reviewing Guild Moderator's identifier and the review timestamp must be stored together.
