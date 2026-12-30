# Use Case: Moderate Guild Message

## Overview

**Use Case ID:** UC-002  
**Use Case Name:** Moderate Guild Message  
**Primary Actor:** Guild Member  
**Secondary Actors:** Discord, Decision Engine, Media Classifier  
**Goal:** Evaluate a message posted or edited in a Guild through deterministic local filtering, conversational context, and System One AI moderation so that policy violations are enforced or flagged for human review while clean messages remain unpersisted.  
**Trigger:** Guild Member posts a new message or edits an existing message in a Guild channel on Discord.  
**Status:** Draft  

**Requirements:** [FR-002, FR-003, FR-004, FR-005, FR-006, FR-008, FR-009, FR-017, FR-018, FR-020, NFR-004, NFR-005, NFR-006, NFR-011, C-003, C-004, C-007](../requirements.md)

## Preconditions

- The bot is installed in the Guild and connected to Discord.
- Instance Decision Engine settings are configured.

## Main Success Scenario

1. Discord delivers the new or edited Guild message event from the Guild Member to System.
2. System loads the Guild configuration (initializing it from bootstrap defaults under `UC-004 BR-001` if absent), checks Guild Exemptions, and confirms that the message is not sent by the moderation bot itself and matches no `Role`, `Channel`, or `Bot` Exemption stored for the Guild (BR-001, BR-002).
3. System evaluates deterministic Local Filter rules for the Guild (Guild-wide flood rate limits for newly posted messages, excessive mentions, and Guild-specific plus opted-in global blocked domains including subdomains) and computes deterministic author and message metadata (account tenure, Guild tenure, active Violation Record count, and link count) (BR-002, BR-003).
4. System reads the Guild channel's volatile Context Buffer (up to 5 recent truncated messages within the 15-minute TTL, plus any replied-to message), the Guild's enabled Moderation Rules, stored Guild Exceptions, and a safe channel label (BR-002, BR-004, BR-005).
5. System acquires a per-Guild AI concurrency permit so the Guild stays within its configured concurrency ceiling (BR-006).
6. System evaluates the message content in parallel: submitting text, conversational context, author metadata, enabled Moderation Rules, and Guild Exceptions to the Decision Engine in a single Jev-compatible typed-primitive evaluation (`Choice`, `Score`, and `Noul`, including the prompt-injection check), and — when the optional Media Classifier is configured and the message includes supported image attachments or animated GIF preview frames — submitting those media items to the Media Classifier (BR-007, BR-008, BR-009).
7. System combines the evaluation results using strictest-zone precedence across eligible Decision Engine violation checks, prompt-injection escalation, and Media Classifier, routes the outcome into the High Confidence Zone based on the Guild's thresholds, and confirms that Shadow Mode is disabled for the Guild (BR-010, BR-011).
8. System invokes `UC-006 Apply Enforcement Action` with the violation details scoped to the Guild (truncated message excerpt — or `[media attachment]` for textless media — highest-precedence detection source, violation category, calibrated confidence score, High confidence zone, optional triggering Moderation Rule link, and retention expiry timestamp) so `UC-006` executes enforcement, persists the Violation Record in status `Enforced` with its applied action, and posts to the Moderation Log when configured, then System releases the per-Guild AI concurrency permit (BR-002, BR-012, BR-013).

## Alternative Flows

### A1: Message Exempt from Moderation

**Trigger:** Message is sent by the moderation bot itself or matches a `Role`, `Channel`, or `Bot` Exemption stored for the Guild (step 2)  
**Flow:**

1. System skips all further Local Filter and AI moderation steps without persisting any Violation Record (BR-001).
2. Use case ends.

### A2: Local Filter Violation Detected

**Trigger:** Local Filter detects a flood burst (`flood_spam`), excessive mentions (`excessive_mentions`), or a blocked domain (`blocked_domain`) from the Guild blocklist or opted-in global blocklist (step 3)  
**Flow:**

1. System prepares the deterministic violation details scoped to the Guild: truncated message excerpt, detection source `LocalFilter`, violation category (`flood_spam`, `excessive_mentions`, or `blocked_domain`), empty confidence score, confidence zone `Deterministic`, and expiry timestamp computed from the Guild's retention period (BR-002, BR-003, BR-012).
2. When Shadow Mode is enabled for the Guild, System persists the Violation Record in status `ShadowLogged` with empty applied action, posts the Shadow Mode proposal to the Guild's Moderation Log through Discord when configured (or leaves the Moderation Log reference empty and logs an operational warning under BR-013), updates the Context Buffer when text is present, and leaves the message untouched without penalizing the Guild Member (BR-004).
3. When Shadow Mode is disabled for the Guild, System invokes `UC-006 Apply Enforcement Action` with the prepared violation details so `UC-006` executes enforcement, persists the Violation Record in status `Enforced` with its applied action, and posts to the Moderation Log when configured.
4. Use case ends.

### A3: Per-Guild AI Concurrency Limit Reached

**Trigger:** The Guild has no available AI concurrency permit (step 5)  
**Flow:**

1. System logs the per-Guild concurrency saturation incident without invoking the Decision Engine or Media Classifier (BR-006, BR-014).
2. System updates the volatile Context Buffer for the Guild channel when text is present and allows the message to remain without persisting any Violation Record (BR-004, BR-014).
3. Use case ends.

### A4: No Evaluable Text or Configured Media Classifier

**Trigger:** Message contains no text content and either has no supported image (`JPEG`, `PNG`, `WebP`) or animated `GIF` attachments or the optional Media Classifier is not configured (step 6)  
**Flow:**

1. System releases the per-Guild AI concurrency permit without invoking the Decision Engine or Media Classifier and without persisting any Violation Record (BR-008).
2. Use case ends.

### A5: Partial AI Provider Failure

**Trigger:** One of the parallel AI providers (Decision Engine or Media Classifier) fails, times out, or returns a rate-limit rejection while the other provider returns a valid result (step 6)  
**Flow:**

1. System logs the failed provider incident without exposing credentials.
2. System retains the surviving provider's evaluation result as the input for Confidence Zone routing.
3. Use case continues at step 7.

### A6: Total AI Provider Failure (Fail-Open)

**Trigger:** Every invoked AI provider returns an error, times out, or returns a rate-limit rejection (step 6)  
**Flow:**

1. System logs the provider failure incident without exposing credentials and releases the per-Guild AI concurrency permit (BR-014).
2. System updates the volatile Context Buffer for the Guild channel when text is present and allows the message to remain in the Guild without persisting any Violation Record (BR-004, BR-014).
3. Use case ends.

### A7: Shadow Mode Enabled for AI Violation

**Trigger:** Routing places the message in the High or Uncertain Confidence Zone while Shadow Mode is enabled for the Guild (step 7)  
**Flow:**

1. System records a Violation Record scoped to the Guild with truncated message excerpt (or `[media attachment]` for textless media under BR-012), highest-precedence detection source, violation category, calibrated confidence score, corresponding confidence zone (`High` or `Uncertain`), status `ShadowLogged`, empty applied action, optional triggering Moderation Rule link, and expiry timestamp (BR-002, BR-010, BR-012).
2. When a Moderation Log channel is configured for the Guild, System posts the Shadow Mode proposal through Discord and stores the resulting Moderation Log message reference on the Violation Record; otherwise, or if Discord rejects posting, System leaves the reference empty and logs an operational warning (BR-013).
3. System releases the per-Guild AI concurrency permit and updates the volatile Context Buffer for the Guild channel when text is present without deleting the message or penalizing the Guild Member (BR-004).
4. Use case ends.

### A8: Uncertain Confidence Zone (Flag for Human Review)

**Trigger:** Routing places the message in the Uncertain Confidence Zone — including when the prompt-injection check forces Uncertain routing — while Shadow Mode is disabled for the Guild (step 7)  
**Flow:**

1. System records a Violation Record scoped to the Guild with truncated message excerpt (or `[media attachment]` for textless media under BR-012), highest-precedence detection source, violation category, calibrated confidence score, confidence zone `Uncertain`, status `PendingReview`, empty applied action, optional triggering Moderation Rule link, and expiry timestamp (BR-002, BR-009, BR-010, BR-011, BR-012).
2. When a Moderation Log channel is configured for the Guild, System posts a silent flag with interactive Approve and Pardon actions through Discord and stores the Moderation Log message reference on the Violation Record; otherwise, or if Discord rejects posting, System leaves the reference empty and logs an operational warning (BR-013).
3. System releases the per-Guild AI concurrency permit and updates the volatile Context Buffer for the Guild channel when text is present without deleting the message or penalizing the Guild Member (BR-004).
4. Use case ends.

### A9: Low Confidence Zone (Clean Message)

**Trigger:** Routing places the message in the Low Confidence Zone across all evaluated checks (step 7)  
**Flow:**

1. System releases the per-Guild AI concurrency permit.
2. System updates the volatile Context Buffer for the Guild channel with the truncated message excerpt when text is present without persisting any Violation Record or logging message content (BR-004, BR-011).
3. Use case ends.

## Postconditions

### Success Postconditions

- High-confidence violations (and deterministic Local Filter violations when Shadow Mode is disabled) are enforced through `UC-006 Apply Enforcement Action` and persisted as `Enforced` Violation Records scoped to the Guild with a non-empty applied action.
- Uncertain-zone evaluations and Shadow Mode proposals are persisted as Violation Records (`PendingReview` or `ShadowLogged`) with empty applied action and posted to the Guild's Moderation Log when configured, without deleting the message or penalizing the Guild Member.
- Clean messages remain unpersisted in persistent storage and exist only as bounded truncated excerpts in the volatile Context Buffer.
- The per-Guild AI concurrency permit is released before completion.

### Failure Postconditions

- No clean, exempt, or fail-open message is persisted to persistent storage or written to application logs.
- No Guild Member is penalized and no message is deleted when AI evaluation fails, when per-Guild concurrency rejects AI evaluation, or when Shadow Mode is enabled.
- No per-Guild AI concurrency permit remains held after evaluation finishes or fails.
- Configuration, Context Buffer entries, and Violation Records belonging to any other Guild remain isolated and unaffected.

## Business Rules

### BR-001: Self-Bot and Exemption Bypass

Messages sent by the moderation bot itself are always ignored automatically. Messages from any other account — including other bot accounts — undergo moderation evaluation unless they match a `Role`, `Channel`, or `Bot` Exemption stored for the Guild (`UC-001 BR-002`).

### BR-002: Guild Scoping Isolation

Every configuration lookup, Exemption check, blocklist lookup, Moderation Rule evaluation, Guild Exception lookup, Context Buffer access, and Violation Record write is strictly scoped to the Guild where the message event originated (`UC-001 BR-003`).

### BR-003: Deterministic Local Filter Checks

Before invoking any AI provider, System evaluates three deterministic Local Filter rules for the Guild in fixed precedence order — first `flood_spam`, then `excessive_mentions`, then `blocked_domain` — stopping at the first match and assigning its violation category:
- Flood rate limit (`flood_spam`): counts newly posted messages per Guild Member across the whole Guild within the configured flood window; edited messages do not increment the flood counter.
- Excessive mentions (`excessive_mentions`): counts user and role mentions in a single new or edited message (counting broadcast `@everyone` or `@here` as one role mention) against the Guild's maximum mentions limit.
- Domain blocklist (`blocked_domain`): extracts normalized lowercase hostnames from URLs in new or edited messages and matches both exact blocked domains and any subdomain of a blocked domain from the Guild blocklist plus enabled global blocked domains whenever the Guild opts into the global blocklist.

### BR-004: Bounded Volatile Context Buffer

Clean messages exist strictly in the volatile Context Buffer keyed by Guild and channel, keeping at most 5 messages per channel truncated to at most 500 characters each with a 15-minute TTL within the capacity bounds of `NFR-011`. Re-evaluated edited messages refresh their buffered excerpt when retained, and clean messages are never written to persistent storage or application logs.

### BR-005: Obfuscated Private Channel Context

When Discord returns the obfuscated channel name `___hidden___` or withholds metadata for a private channel, System substitutes the masked channel label (`UC-001 BR-006`) in evaluation context without failing moderation.

### BR-006: Per-Guild AI Concurrency Ceiling

Each Guild may hold at most its configured maximum concurrent AI evaluations (between 1 and 50) simultaneously so a message burst in one Guild cannot starve other Guilds or exhaust global provider rate limits.

### BR-007: Single Parallel System One Text Evaluation

Non-exempt messages containing text (including edited message text) are evaluated in a single parallel request to the configured Jev-compatible Decision Engine endpoint using typed primitives: a `Choice` check selecting one built-in violation category from `none`, `spam_scam`, `harassment`, `nsfw`, or `offtopic`; a `Score` check for severity; and `Noul` checks for phishing/scam, sarcasm/joke context, prompt injection, and each enabled Guild Moderation Rule — supplied with the Context Buffer, deterministic author metadata, and stored Guild Exceptions. The severity (`Score`) and sarcasm/joke context (`Noul`) outputs serve strictly as contextual evaluation signals and never trigger a violation or Confidence Zone escalation on their own.

### BR-008: Optional Image Media Classification

Supported image attachments (`JPEG`, `PNG`, `WebP`) and animated `GIF` preview frames are submitted to the OpenAI `omni-moderation-latest` Media Classifier in parallel with text evaluation only when Media Classifier credentials are configured; otherwise System runs in text-only mode and skips standalone media-only messages. Media Classifier results carry the highest-scoring category label reported by the provider, defaulting to `media_policy_violation` when no specific label is returned.

### BR-009: Prompt Injection Signal Escalation

Every Decision Engine evaluation includes a dedicated `Noul` check for prompt-injection attempts. Whenever that check reaches at least the Guild's Uncertain Confidence Zone threshold, System overrides any Low-zone verdict from other checks and routes the message to at least the Uncertain Confidence Zone (`PendingReview`, or `ShadowLogged` when Shadow Mode is enabled) with violation category `prompt_injection` for human review.

### BR-010: Strictest-Zone Precedence and Deterministic Tie-Breaking

Eligible violation candidates within Decision Engine are the phishing/scam check (violation category `spam_scam`), the built-in violation category check when its selected category is one of `spam_scam`, `harassment`, `nsfw`, or `offtopic` (ignoring `none`), and each enabled Guild Moderation Rule (violation category `custom_rule` linked to that rule); severity and sarcasm/joke context do not enter violation candidate selection. Within Decision Engine, the candidate with the strictest Confidence Zone (`High > Uncertain > Low`) and highest calibrated probability wins, breaking exact probability ties in deterministic order: first the phishing/scam check, then the built-in violation category check, then enabled Moderation Rules in ascending alphabetical order of rule code. Across providers (Decision Engine and Media Classifier), the strictest Confidence Zone and highest calibrated probability win, producing a single Violation Record whose detection source (`DecisionEngine` or `MediaClassifier`), violation category, calibrated confidence score, and optional Moderation Rule link come from the winning source (with Decision Engine winning an exact tie).

### BR-011: Three-Zone Confidence Threshold Routing

Using the Guild's configured thresholds (where the Uncertain threshold is strictly less than the High threshold, both between 0 and 1 inclusive), a violation probability greater than or equal to the High threshold routes to `High`, a probability greater than or equal to the Uncertain threshold and strictly below the High threshold routes to `Uncertain`, and a probability strictly below the Uncertain threshold routes to `Low`.

### BR-012: Violation Record Persistence and Expiry

Only flagged, Shadow Mode, or enforced messages create a Violation Record. Each record stores a non-empty message excerpt truncated to at most 500 characters (storing `[media attachment]` when a flagged media-only message contains no text), an optional reference to the triggering enabled Moderation Rule of the same Guild, and an expiry timestamp equal to creation time plus the Guild's configured retention period.

### BR-013: Unconfigured or Unavailable Moderation Log Fallback

When a Guild has no configured Moderation Log channel or Discord rejects posting a Moderation Log entry, System still persists the Violation Record with an empty Moderation Log message reference, logs an operational warning without exposing credentials or clean messages, and continues automatic High-zone enforcement when Shadow Mode is disabled.

### BR-014: Fail-Open Degradation

When per-Guild AI concurrency is saturated or all invoked AI providers fail, time out, or return rate-limit rejections, System fails open: deterministic Local Filter rules remain enforced, no Violation Record is created for the failed AI evaluation, and the message is allowed through without blocking Guild chat.
