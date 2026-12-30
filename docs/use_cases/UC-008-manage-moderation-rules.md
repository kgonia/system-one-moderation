# Use Case: Manage Moderation Rules

## Overview

**Use Case ID:** UC-008  
**Use Case Name:** Manage Moderation Rules  
**Primary Actor:** Guild Administrator  
**Secondary Actors:** Discord  
**Goal:** Add, list, update, enable, disable, or remove natural-language Moderation Rules for a Guild so that the Decision Engine enforces community-specific rules within predictable token budgets.  
**Trigger:** Guild Administrator initiates a Moderation Rule management command in a Guild through Discord.  
**Status:** Draft  

**Requirements:** [FR-015, NFR-004](../requirements.md)

## Preconditions

- The bot is installed in the Guild and connected to Discord.
- Guild configuration is initialized for the Guild.

## Main Success Scenario

1. Guild Administrator submits a Moderation Rule management request for the Guild: to add a new rule (providing unique rule code, natural-language description, and optional notification template), to list rules, to update or toggle an existing rule by rule code, or to remove a rule by rule code.
2. System verifies through Discord that the requesting user holds Guild Administrator privileges in the Guild (`UC-001 BR-001`).
3. For an add request, System validates the rule code format and uniqueness within the Guild, validates description and notification template lengths, and verifies that adding the enabled rule does not exceed the Guild's active Moderation Rule count or total character caps (BR-001, BR-002, BR-003).
4. System stores the new enabled Moderation Rule scoped exclusively to the Guild with creation and update timestamps (`UC-001 BR-003`).
5. System sends a confirmation message through Discord displaying the rule code, enabled state, and remaining active Moderation Rule capacity.

## Alternative Flows

### A1: Requesting User Lacks Privileges

**Trigger:** Requesting user does not hold Guild Administrator privileges in the Guild (step 2)  
**Flow:**

1. System rejects the request and sends an authorization error message through Discord.
2. Use case ends.

### A2: List Moderation Rules

**Trigger:** Guild Administrator requested to list Moderation Rules for the Guild (step 3)  
**Flow:**

1. System retrieves all stored Moderation Rules scoped to the Guild (`UC-001 BR-003`).
2. System sends the list displaying each rule's code, enabled state, description, optional notification template, and active character usage — or an empty-list notice if none exist — through Discord.
3. Use case ends.

### A3: Update or Toggle Moderation Rule

**Trigger:** Guild Administrator requested to update the description, notification template, or enabled state of an existing Moderation Rule by code in the Guild (step 3)  
**Flow:**

1. System validates the updated lengths and verifies that the resulting set of enabled Moderation Rules stays within the Guild's count and character caps (BR-002, BR-003).
2. System persists the updated Moderation Rule and updated timestamp scoped to the Guild (`UC-001 BR-003`).
3. System sends a confirmation message through Discord; if Discord rejects or rate-limits confirmation delivery, System retains the committed update and logs the failure so the Guild Administrator can list Moderation Rules or safely retry the command.
4. Use case ends.

### A4: Remove Moderation Rule

**Trigger:** Guild Administrator requested to remove an existing Moderation Rule by code in the Guild (step 3)  
**Flow:**

1. System removes the matching Moderation Rule scoped to the Guild, detaching any historical Violation Record links to preserve audit history without dangling references (`UC-001 BR-003`, BR-004).
2. System sends a confirmation message through Discord; if Discord rejects or rate-limits confirmation delivery, System retains the committed deletion and logs the failure so the Guild Administrator can list Moderation Rules to verify state.
3. Use case ends.

### A5: Moderation Rule Not Found

**Trigger:** Guild Administrator requested to update, toggle, or remove a rule code that does not exist in the Guild (step 3)  
**Flow:**

1. System informs the Guild Administrator through Discord that no Moderation Rule with the specified code exists in the Guild.
2. Use case ends.

### A6: Duplicate Rule Code or Invalid Field Length

**Trigger:** Rule code already exists in the Guild on an add request, is blank or invalidly formatted, or description or notification template exceeds allowed character lengths (step 3)  
**Flow:**

1. System rejects the request and sends a descriptive validation error message through Discord (BR-001, BR-002).
2. Use case ends.

### A7: Active Moderation Rule Cap Reached

**Trigger:** Adding or enabling the Moderation Rule would exceed the Guild's maximum enabled rule count or total enabled rule character cap (step 3)  
**Flow:**

1. System rejects the request and informs the Guild Administrator through Discord of current active rule count and character usage so an existing rule can be shortened, disabled, or removed first (BR-003).
2. Use case ends.

### A8: Discord Authorization Failure

**Trigger:** Discord returns an error or rate-limit rejection while verifying Guild Administrator privileges (step 2)  
**Flow:**

1. System aborts without modifying stored rules, logs the failure, and sends a temporary-error notice if Discord accepts a reply.
2. Use case ends.

### A9: Confirmation Delivery Failure After Persistence

**Trigger:** Discord returns an error or rate-limit rejection while delivering the confirmation message after Moderation Rule persistence (step 5)  
**Flow:**

1. System retains the committed Moderation Rule and logs the confirmation delivery failure so the Guild Administrator can list Moderation Rules to verify state.
2. Use case ends.

## Postconditions

### Success Postconditions

- When adding or updating a Moderation Rule, the rule is stored scoped to the Guild and enabled rules are included in subsequent Decision Engine evaluations.
- When listing Moderation Rules, all rules of the Guild and active budget usage are displayed without exposing any other Guild's rules.
- When removing a Moderation Rule, the rule is deleted and no longer evaluated while historical Violation Records remain intact.

### Failure Postconditions

- When authorization, validation, or active-rule capacity checks fail before persistence, no Moderation Rule is created, modified, or removed in the Guild's configuration.
- Moderation Rules belonging to any other Guild remain unchanged and unexposed.

## Business Rules

### BR-001: Unique Normalized Rule Code

Each Moderation Rule code is normalized to lowercase alphanumeric characters, hyphens, or underscores between 1 and 50 characters and must be unique within its Guild.

### BR-002: Rule Description and Template Lengths

Each Moderation Rule description must be non-empty and at most 500 characters long. An optional notification template must be at most 500 characters long.

### BR-003: Per-Guild Active Rule Count and Character Caps

A Guild may have at most 10 enabled Moderation Rules whose combined description length does not exceed 2,500 characters. Disabled rules do not count against these active caps until re-enabled.

### BR-004: Safe Audit History Preservation on Rule Removal

Deleting a Moderation Rule clears its reference on any existing Violation Records for the Guild rather than deleting those historical Violation Records.
