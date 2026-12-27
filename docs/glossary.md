# Glossary

| Term | Definition | Avoid |
|---|---|---|
| Confidence Zone | One of three configurable probability ranges (High, Uncertain, Low) that routes a Decision Engine evaluation to automatic Enforcement Actions, human review, or no action. | Bucket |
| Context Buffer | An in-memory, short-lived sliding window of recent channel messages and replied-to messages kept in RAM to supply conversational context without persisting clean messages. | Transcript |
| Decision Engine | A pluggable System One AI provider interface that evaluates a message state against typed primitives (`Choice`, `Score`, `Noul`) and returns calibrated probabilities. | Chatbot |
| Enforcement Action | A concrete moderation measure applied to a message or Guild Member (templated direct-message warning, message deletion, timeout, kick, or ban) selected by progressive escalation rules. | Punishment, Sanction |
| Exemption | A configured bypass rule that excludes specific roles, channels, or bot accounts from moderation evaluation. | Whitelist |
| Guild | A Discord community identified by a unique `guild_id` that owns isolated configuration, Moderation Rules, Guild Exceptions, and Violation Records. | Tenant, Workspace |
| Guild Administrator | A Discord user with administrative privileges in a Guild who configures rules, Confidence Zone thresholds, channels, Shadow Mode, and retention settings. | Admin |
| Guild Exception | A capped, moderator-approved example of acceptable local phrasing created from a Pardon and supplied as context in future Decision Engine evaluations for that Guild. | Allowlist |
| Guild Member | A participant in a Guild who sends or edits messages and attachments evaluated by the moderation pipeline. | Chatter |
| Guild Moderator | A Discord user with moderation privileges in a Guild who reviews Moderation Log flags, approves or pardons borderline cases, and manages Guild Exceptions. | |
| Local Filter | The deterministic, zero-cost pre-evaluation layer (Layer 0) that enforces Exemptions, flood rate limits, excessive-mention checks, domain blocklists, and metadata extraction before any AI call. | |
| Media Classifier | The optional image moderation adapter (`omni-moderation-latest`) that evaluates image attachments and animated GIF preview frames independently of text evaluation. | Vision Model |
| Moderation Log | A designated Guild text channel where the bot posts automated Enforcement Actions, uncertain-zone flags with interactive review buttons, and Shadow Mode proposals. | Audit Channel |
| Moderation Rule | A natural-language policy statement defined for a Guild and evaluated by the Decision Engine alongside built-in safety checks. | |
| Operator | A person or team deploying and maintaining a self-hosted instance of System One Moderation, managing Docker containers, PostgreSQL, and environment secrets. | Deployer, Sysadmin |
| Pardon | A Guild Moderator's decision to mark a flagged or actioned message as a false positive, optionally recording a Guild Exception. | Forgive |
| Shadow Mode | An observation-only operating mode for a Guild in which proposed moderation decisions are logged to the Moderation Log without deleting messages or penalizing Guild Members. | Dry Run, Silent Mode |
| Violation Record | A persisted PostgreSQL audit entry storing metadata and excerpts of a flagged or enforced message for a Guild until its retention period expires. | Strike, Infraction |
