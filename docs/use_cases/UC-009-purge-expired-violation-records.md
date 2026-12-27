# Use Case: Purge Expired Violation Records

## Overview

**Use Case ID:** UC-009  
**Use Case Name:** Purge Expired Violation Records  
**Primary Actor:** Scheduler  
**Goal:** Automatically delete persisted Violation Records whose retention period has expired across all Guilds while preserving anonymized Guild Exceptions so personal data is never kept beyond each Guild's retention policy.  
**Trigger:** Scheduled retention cleanup interval elapses.  
**Status:** Draft  

**Requirements:** [FR-019, NFR-004, C-007](../requirements.md)

## Preconditions

- The application instance is running with persistent storage available.

## Main Success Scenario

1. Scheduler triggers the periodic Violation Record retention purge job.
2. System identifies all persisted Violation Records whose expiry timestamp is earlier than or equal to the current time (BR-001).
3. System detaches any Guild Exceptions referencing those expired Violation Records so anonymized Guild Exceptions survive purging without dangling references (BR-002, `UC-007 BR-001`).
4. System permanently deletes the expired Violation Records in bounded batches without touching non-expired records or any other Guild data (BR-001, BR-003).
5. System logs the total count of purged Violation Records without logging message excerpts or personal user identifiers (BR-004).

## Alternative Flows

### A1: No Expired Violation Records Found

**Trigger:** No persisted Violation Record has an expiry timestamp earlier than or equal to the current time (step 2)  
**Flow:**

1. System records zero deletions and completes the purge cycle cleanly.
2. Use case ends.

## Postconditions

### Success Postconditions

- Every Violation Record with an expiry timestamp earlier than or equal to the purge execution time is permanently deleted from persistent storage.
- Every Guild Exception that referenced a purged Violation Record remains intact with its source Violation Record link cleared.
- Non-expired Violation Records remain intact for their respective Guilds.

### Failure Postconditions

- No non-expired Violation Record is deleted.
- No Guild Exception is deleted during Violation Record purging.
- No personal data or message excerpts from Violation Records are written to application logs.

## Business Rules

### BR-001: Expiry Eligibility

A Violation Record is eligible for deletion if and only if its stored expiry timestamp (computed from creation time plus the Guild's retention period) is less than or equal to the purge execution timestamp, regardless of status (`PendingReview`, `Enforced`, `Pardoned`, or `ShadowLogged`).

### BR-002: Guild Exception Detachment Before Deletion

Before deleting an expired Violation Record, System clears the source Violation Record reference on any linked Guild Exception so the anonymized exception persists intact (`UC-007 BR-001`).

### BR-003: Bounded Batch Deletion

Expired Violation Records are purged in bounded batches (default 500 records per batch) to avoid long-running locks during large cleanup cycles.

### BR-004: Privacy-Preserving Purge Logging

Retention purge logs record only aggregate counts and execution duration, never message excerpts or Discord user identifiers.
