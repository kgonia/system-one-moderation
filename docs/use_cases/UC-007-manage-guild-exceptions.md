# Use Case: Manage Guild Exceptions

## Overview

**Use Case ID:** UC-007  
**Use Case Name:** Manage Guild Exceptions  
**Primary Actor:** Guild Moderator  
**Secondary Actors:** Discord  
**Goal:** Save an anonymized Guild Exception from a Pardon, list stored Guild Exceptions, or remove outdated exceptions so that the Decision Engine respects local Guild phrasing without unbounded prompt growth.  
**Trigger:** Guild Moderator initiates a Guild Exception command or selects the save-exception option after a Pardon in Discord.  
**Status:** Draft  

**Requirements:** [FR-014, NFR-004](../requirements.md)

## Preconditions

- The bot is installed in the Guild and connected to Discord.
- Guild configuration is initialized for the Guild.

## Main Success Scenario

1. Guild Moderator submits a Guild Exception request for the Guild: to save an anonymized phrasing example (with optional rationale and optional source Violation Record identifier from a Pardon), to list stored Guild Exceptions, or to remove an existing Guild Exception by its identifier.
2. System verifies through Discord that the requesting user holds Guild Moderator privileges in the Guild (`UC-005 BR-001`).
3. For a save request, System validates that the anonymized phrasing example is non-empty and within the maximum single-exception character length, verifies that any referenced source Violation Record belongs to the Guild and is in status `Pardoned` without an existing Guild Exception, and confirms that adding the entry stays within the Guild's exception count and total character caps (BR-001, BR-002, BR-003, BR-004).
4. System stores the new Guild Exception scoped to the Guild without any author user identifier, recording the creating Guild Moderator's identifier and timestamp (BR-001, BR-004).
5. System sends a confirmation message through Discord displaying the stored Guild Exception identifier and remaining Guild Exception capacity.

## Alternative Flows

### A1: Requesting User Lacks Moderator Privileges

**Trigger:** Requesting user does not hold Guild Moderator privileges in the Guild (step 2)  
**Flow:**

1. System rejects the request and sends an authorization error message through Discord.
2. Use case ends.

### A2: List Guild Exceptions

**Trigger:** Guild Moderator requested to list stored Guild Exceptions for the Guild (step 3)  
**Flow:**

1. System retrieves all stored Guild Exceptions scoped to the Guild (`UC-001 BR-003`).
2. System sends the list displaying each exception's identifier, anonymized phrasing example, optional rationale, and total character usage — or an empty-list notice if none exist — through Discord.
3. Use case ends.

### A3: Remove Guild Exception

**Trigger:** Guild Moderator requested to remove an existing Guild Exception matching the provided identifier in the Guild (step 3)  
**Flow:**

1. System deletes the matching Guild Exception scoped to the Guild (`UC-001 BR-003`).
2. System sends a confirmation message through Discord; if Discord rejects or rate-limits confirmation delivery, System retains the committed deletion and logs the failure so the Guild Moderator can list Guild Exceptions to verify state.
3. Use case ends.

### A4: Guild Exception to Remove Not Found

**Trigger:** Guild Moderator requested to remove a Guild Exception identifier that does not exist in the Guild (step 3)  
**Flow:**

1. System informs the Guild Moderator through Discord that no matching Guild Exception exists for the Guild.
2. Use case ends.

### A5: Validation Error or Invalid Source Violation Record

**Trigger:** Phrasing example is empty, exceeds the maximum character length, or references a Violation Record that does not belong to the Guild, is not `Pardoned`, or already originated a Guild Exception (step 3)  
**Flow:**

1. System rejects the request and explains the validation error through Discord (BR-002, BR-004).
2. Use case ends.

### A6: Guild Exception Cap Reached

**Trigger:** Adding the new Guild Exception would exceed the Guild's maximum exception count or total character cap (step 3)  
**Flow:**

1. System rejects the request and informs the Guild Moderator through Discord of the current count and character usage so an older Guild Exception can be removed first (BR-003).
2. Use case ends.

### A7: Discord Authorization Failure

**Trigger:** Discord returns an error or rate-limit rejection while verifying Guild Moderator privileges (step 2)  
**Flow:**

1. System aborts without modifying stored exceptions, logs the failure, and sends a temporary-error notice if Discord accepts a reply.
2. Use case ends.

### A8: Confirmation Delivery Failure After Persistence

**Trigger:** Discord returns an error or rate-limit rejection while delivering the confirmation message after Guild Exception persistence (step 5)  
**Flow:**

1. System retains the committed Guild Exception and logs the confirmation delivery failure so the Guild Moderator can list Guild Exceptions to verify state.
2. Use case ends.

## Postconditions

### Success Postconditions

- When saving a Guild Exception, the anonymized phrasing example is persisted scoped to the Guild without any author user identifier and included in future Decision Engine evaluations for that Guild.
- When listing Guild Exceptions, all stored exceptions for the Guild and their capacity usage are displayed without exposing any other Guild's data.
- When removing a Guild Exception, the entry is deleted and excluded from future Decision Engine evaluations.

### Failure Postconditions

- When authorization, validation, or capacity checks fail before persistence, no Guild Exception is created, modified, or deleted in the Guild's configuration.
- Guild Exceptions belonging to any other Guild remain unchanged and unexposed.

## Business Rules

### BR-001: Anonymized Exception Storage and Survival

Guild Exceptions store only the moderator-approved anonymized phrasing example and optional rationale without storing the original message author's user identifier. Stored Guild Exceptions survive automatic purging of their originating Violation Record (with the source link cleared upon purge).

### BR-002: Single-Exception Length Limit

Each Guild Exception phrasing example must be non-empty and at most 300 characters long, and any optional rationale must be at most 255 characters long.

### BR-003: Per-Guild Exception Count and Character Caps

A Guild may store at most 20 Guild Exceptions whose combined phrasing text length does not exceed 2,000 characters.

### BR-004: Source Violation Record Eligibility

When a Guild Exception references an originating Violation Record, that record must belong to the same Guild, have status `Pardoned`, and not already be linked to another Guild Exception.
