# Use Case: Configure Instance Settings

## Overview

**Use Case ID:** UC-003  
**Use Case Name:** Configure Instance Settings  
**Primary Actor:** Operator  
**Goal:** Configure the Decision Engine endpoint, credentials, optional Media Classifier credentials, global blocklist seed, and default Guild bootstrap parameters so that the self-hosted instance starts in a validated, secure state.  
**Trigger:** Operator provides instance configuration and starts the application.  
**Status:** Draft  

**Requirements:** [FR-007, NFR-006, C-003, C-004](../requirements.md)

## Preconditions

- The deployment environment provides configuration files or environment variables for the instance.
- Persistent storage is reachable for the instance.

## Main Success Scenario

1. Operator supplies instance settings including Discord bot credentials, the Jev-compatible Decision Engine base URL, model identifier, Decision Engine credentials, optional Media Classifier credentials, and optional Guild bootstrap defaults, and starts the instance.
2. System validates that mandatory settings are present and structurally valid — including a valid scheme and host for the Decision Engine base URL, a non-empty model identifier, and valid default threshold ranges when bootstrap defaults are provided (BR-001, BR-002).
3. System checks whether optional Media Classifier credentials are present and activates image classification mode accordingly (BR-003).
4. System applies any Operator-supplied global blocked domain entries into instance storage and records sanitized startup diagnostics without exposing credentials (BR-004, BR-005).
5. System marks the instance ready to connect to Discord and process Guild events.

## Alternative Flows

### A1: Missing or Malformed Mandatory Configuration

**Trigger:** One or more required settings (Discord bot credentials, Decision Engine base URL, model identifier, or Decision Engine credentials) are missing or structurally invalid (step 2)  
**Flow:**

1. System logs the names of the missing or invalid configuration keys without printing secret values (BR-005).
2. System aborts startup before connecting to Discord.
3. Use case ends.

### A2: Invalid Bootstrap Default Thresholds

**Trigger:** Operator supplied Guild bootstrap defaults with an Uncertain Confidence Zone threshold greater than or equal to the High Confidence Zone threshold or out-of-range limits (step 2)  
**Flow:**

1. System logs which bootstrap default values violate allowed bounds (BR-002).
2. System aborts startup before modifying persistent configuration or connecting to Discord.
3. Use case ends.

### A3: Optional Media Classifier Credentials Omitted

**Trigger:** Optional Media Classifier credentials are not supplied in instance configuration (step 3)  
**Flow:**

1. System starts in text-only moderation mode, disables the Media Classifier adapter, and logs an informational notice confirming text-only operation (BR-003).
2. Use case continues at step 4.

## Postconditions

### Success Postconditions

- Instance settings are validated and loaded in memory with the configured Jev-compatible Decision Engine endpoint and model identifier.
- Optional Media Classifier support is enabled if and only if Media Classifier credentials were provided.
- No secret credential values appear in startup logs.

### Failure Postconditions

- The instance does not connect to Discord with incomplete or invalid settings.
- No secret credential values are written to application logs or error outputs.
- Existing persistent Guild configurations remain unchanged.

## Business Rules

### BR-001: Mandatory Decision Engine Endpoint Settings

Startup requires Discord bot credentials, a valid absolute URL for the Jev-compatible Decision Engine endpoint, a non-empty model identifier (defaulting to `jev-1.16.0` when omitted), and Decision Engine credentials.

### BR-002: Valid Bootstrap Default Bounds

When optional Guild bootstrap defaults are supplied, the Uncertain Confidence Zone threshold must be strictly less than the High Confidence Zone threshold (both between 0 and 1 inclusive), the retention period must be between 1 and 365 days, and the per-Guild AI concurrency limit must be between 1 and 50.

### BR-003: Optional Media Classifier Activation

The OpenAI `omni-moderation-latest` Media Classifier is activated exclusively when its credentials are supplied; omitting those credentials must never prevent startup.

### BR-004: Global Blocked Domain Seeding

Operator-managed global blocked domains are normalized to lowercase and stored with uniqueness enforced on the domain name without altering Guild-specific settings.

### BR-005: Secret Redaction in Logs

Application logs, startup diagnostics, and error messages must never output Discord bot credentials, Decision Engine credentials, or Media Classifier credentials.
