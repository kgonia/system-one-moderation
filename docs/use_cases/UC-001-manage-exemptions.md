# Use Case: Manage Exemptions

## Overview

**Use Case ID:** UC-001  
**Use Case Name:** Manage Exemptions  
**Primary Actor:** Guild Administrator  
**Secondary Actors:** Discord  
**Goal:** Add, list, or remove role, channel, or bot Exemptions for a Guild so that trusted accounts and excluded channels bypass moderation evaluation.  
**Trigger:** Guild Administrator initiates an exemption management command in a Guild through Discord.  
**Status:** Draft  

**Requirements:** [FR-001, FR-020, NFR-004](../requirements.md)

## Preconditions

- The bot is installed in the Guild and connected to Discord.
- Guild configuration is initialized for the Guild.

## Main Success Scenario

1. Guild Administrator submits an exemption management request for the Guild: to add an Exemption (providing target type `Role`, `Channel`, or `Bot` and target identifier), to list Exemptions, or to remove an Exemption (providing target type and target identifier).
2. System verifies through Discord that the requesting user holds Guild Administrator privileges in the Guild (BR-001).
3. For an add request, System verifies through Discord that the specified target belongs to the Guild and matches the target type (accepting private channels whose metadata Discord obfuscates or withholds under BR-006), resolves the target display label, and checks that no duplicate Exemption exists and that the Guild has not reached its Exemption limit (BR-002, BR-003, BR-004, BR-005, BR-006).
4. System stores the new Exemption scoped to the Guild together with the Guild Administrator's identifier and timestamp (BR-003).
5. System sends a confirmation message through Discord displaying the target type, resolved or masked display label, and target identifier (BR-006).

## Alternative Flows

### A1: Requesting User Lacks Privileges

**Trigger:** Requesting user does not hold Guild Administrator privileges in the Guild (step 2)  
**Flow:**

1. System rejects the request and sends an authorization error message through Discord.
2. Use case ends.

### A2: List Exemptions

**Trigger:** Guild Administrator requested to list Exemptions for the Guild (step 3)  
**Flow:**

1. System retrieves all stored Exemptions scoped to the Guild (BR-003).
2. System resolves target display labels through Discord, substituting the masked fallback label with the target identifier for any private channel whose metadata Discord obfuscates or withholds (BR-006).
3. System sends the list of Exemptions — showing target type, display label, and target identifier, or an empty-list notice if none exist — to the Guild Administrator through Discord.
4. Use case ends.

### A3: Remove Exemption

**Trigger:** Guild Administrator requested to remove an Exemption matching the provided target type and target identifier that exists in the Guild (step 3)  
**Flow:**

1. System resolves the target display label through Discord, substituting the masked fallback label with the channel identifier if Discord obfuscates or withholds private channel metadata (BR-006).
2. System deletes the matching Exemption scoped to the Guild (BR-003).
3. System sends a confirmation message through Discord displaying the target type, display label, and target identifier to confirm removal; if Discord rejects or rate-limits confirmation delivery, System retains the committed deletion and logs the failure so the Guild Administrator can list Exemptions to verify state.
4. Use case ends.

### A4: Exemption to Remove Not Found

**Trigger:** Guild Administrator requested to remove an Exemption matching a target type and target identifier that does not exist in the Guild (step 3)  
**Flow:**

1. System informs the Guild Administrator through Discord that no matching Exemption exists for the Guild.
2. Use case ends.

### A5: Invalid Target for Guild or Type

**Trigger:** Specified target does not exist in the Guild (excluding private channels with Discord-obfuscated or withheld metadata under BR-006), does not match the selected target type, or identifies the moderation bot itself (step 3)  
**Flow:**

1. System informs the Guild Administrator through Discord that the specified target is invalid for the chosen target type or Guild.
2. Use case ends.

### A6: Duplicate Exemption

**Trigger:** An Exemption for the same target type and target identifier already exists in the Guild (step 3)  
**Flow:**

1. System informs the Guild Administrator through Discord that the specified target is already exempt.
2. Use case ends.

### A7: Exemption Limit Reached

**Trigger:** The Guild already stores the maximum permitted number of Exemptions (step 3)  
**Flow:**

1. System informs the Guild Administrator through Discord that the Exemption limit has been reached and an existing Exemption must be removed first.
2. Use case ends.

### A8: Discord Authorization Lookup Failed

**Trigger:** Discord returns an error or rate-limit rejection while verifying Guild Administrator privileges (step 2)  
**Flow:**

1. System aborts the request without modifying Guild configuration, logs the failure, and sends a temporary-error notice if Discord accepts a reply.
2. Use case ends.

### A9: Discord Target Lookup Failed

**Trigger:** Discord returns an error or rate-limit rejection while validating the target or resolving its display label (step 3)  
**Flow:**

1. System aborts the request without modifying Guild configuration, logs the failure, and sends a temporary-error notice if Discord accepts a reply.
2. Use case ends.

### A10: Confirmation Delivery Failure After Persistence

**Trigger:** Discord returns an error or rate-limit rejection while sending the confirmation message after Exemption persistence (step 5)  
**Flow:**

1. System retains the committed Exemption and logs the confirmation delivery failure so the Guild Administrator can list Exemptions to verify state.
2. Use case ends.

## Postconditions

### Success Postconditions

- When adding an Exemption, the new Exemption is stored scoped to the Guild with the Guild Administrator's identifier and timestamp, and subsequent matching messages bypass moderation evaluation.
- When listing Exemptions, all stored Exemptions of the Guild are displayed with target type, display label, and target identifier without exposing Exemptions from any other Guild and without failing on obfuscated private channels.
- When removing an Exemption, the Exemption matching the target type and target identifier is deleted from the Guild's configuration and subsequent messages from that target undergo normal moderation evaluation.

### Failure Postconditions

- When authorization, target lookup, validation, or limit checks fail before persistence, no Exemption is created, modified, or removed in the Guild's configuration.
- Exemptions belonging to any other Guild remain unchanged and unexposed.

## Business Rules

### BR-001: Guild Administrator Authorization

Only a Discord user holding the `Manage Server` or `Administrator` permission in the target Guild may add, list, or remove Exemptions for that Guild.

### BR-002: Allowed Target Types and Target Eligibility

Each Exemption must specify a target type of `Role`, `Channel`, or `Bot`. A `Role` or `Channel` target must belong to the Guild, and a `Bot` target must identify a Discord bot user account other than the moderation bot itself (the moderation bot's own messages are always ignored automatically and do not consume an Exemption slot).

### BR-003: Guild Scoping Isolation

Every Exemption belongs exclusively to the Guild where the request is submitted. Listing, adding, or removing Exemptions must never read or modify Exemptions belonging to any other Guild.

### BR-004: Exemption Uniqueness

A Guild may store at most one Exemption for a given combination of target type and target identifier.

### BR-005: Maximum Exemptions per Guild

A Guild may store at most 100 Exemptions at any time.

### BR-006: Obfuscated Private Channel Fallback

When Discord returns the obfuscated placeholder channel name `___hidden___` or withholds channel metadata because the bot lacks channel visibility in the Guild, System treats that private channel identifier as a valid `Channel` target for Exemption management and renders it as `Hidden Channel (<channel identifier>)` in add confirmations, listings, and removal confirmations instead of failing or rejecting the target as invalid.
