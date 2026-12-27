# Entity Model

## Entity Relationship Diagram

```mermaid
erDiagram
    GUILD ||--o{ EXEMPTION : "defines"
    GUILD ||--o{ BLOCKED_DOMAIN : "blocks"
    GUILD ||--o{ MODERATION_RULE : "enforces"
    GUILD ||--o{ ESCALATION_STEP : "configures"
    GUILD ||--o{ VIOLATION_RECORD : "records"
    GUILD ||--o{ GUILD_EXCEPTION : "stores"
    MODERATION_RULE ||--o{ VIOLATION_RECORD : "triggers"
    VIOLATION_RECORD ||--o| GUILD_EXCEPTION : "originates"
    GLOBAL_BLOCKED_DOMAIN
```

### GUILD

Stores per-guild moderation settings, Confidence Zone thresholds, Local Filter limits, and retention configuration for a Discord Guild.

| Attribute | Description | Data Type | Length/Precision | Validation Rules |
|---|---|---|---|---|
| guild_id | Discord Guild snowflake identifier | Long | 19 | Primary Key |
| moderation_log_channel_id | Discord text channel identifier for the Moderation Log | Long | 19 | Optional |
| shadow_mode_enabled | Whether Shadow Mode is active for the Guild | Boolean | 1 | Not Null |
| use_global_blocklist | Whether the Guild applies Operator-managed global blocked domains | Boolean | 1 | Not Null |
| high_confidence_threshold | Probability threshold for the High Confidence Zone | Decimal | 5,4 | Not Null, Min: 0, Max: 1 |
| uncertain_confidence_threshold | Probability threshold for the Uncertain Confidence Zone | Decimal | 5,4 | Not Null, Min: 0, Max: 1 |
| max_concurrent_ai_requests | Maximum concurrent AI evaluations permitted for the Guild | Integer | 10 | Not Null, Min: 1, Max: 50 |
| flood_max_messages | Maximum messages allowed per Guild Member within the flood window | Integer | 10 | Not Null, Min: 1, Max: 100 |
| flood_window_seconds | Duration of the Local Filter anti-flood window in seconds | Integer | 10 | Not Null, Min: 1, Max: 300 |
| max_mentions_per_message | Maximum user or role mentions permitted in a single message | Integer | 10 | Not Null, Min: 1, Max: 100 |
| retention_days | Number of days Violation Records are retained before automatic purging and counted for escalation | Integer | 10 | Not Null, Min: 1, Max: 365 |
| created_at | Timestamp when the Guild configuration was initialized | DateTime | - | Not Null |
| updated_at | Timestamp when the Guild configuration was last modified | DateTime | - | Not Null |

#### Constraints

- `uncertain_confidence_threshold` must be strictly less than `high_confidence_threshold`.
- `updated_at` must be greater than or equal to `created_at`.

### EXEMPTION

Defines a role, channel, or bot Exemption that excludes matching traffic from moderation evaluation within a Guild.

| Attribute | Description | Data Type | Length/Precision | Validation Rules |
|---|---|---|---|---|
| id | Unique identifier | Long | 19 | Primary Key, Sequence |
| guild_id | Guild owning the Exemption | Long | 19 | Not Null, Foreign Key (GUILD.guild_id) |
| target_type | Kind of Discord target excluded from moderation | String | 20 | Not Null, Values: Role, Channel, Bot |
| target_id | Discord snowflake identifier of the excluded role, channel, or bot user | Long | 19 | Not Null |
| created_by_user_id | Discord user identifier of the Guild Administrator who created the Exemption | Long | 19 | Not Null |
| created_at | Timestamp when the Exemption was created | DateTime | - | Not Null |

#### Constraints

- A Guild defines each Exemption target at most once (`guild_id`, `target_type`, `target_id` are unique together).

### BLOCKED_DOMAIN

Stores a Guild-specific blocked domain evaluated by the Local Filter to stop phishing and scam links.

| Attribute | Description | Data Type | Length/Precision | Validation Rules |
|---|---|---|---|---|
| id | Unique identifier | Long | 19 | Primary Key, Sequence |
| guild_id | Guild owning the blocked domain entry | Long | 19 | Not Null, Foreign Key (GUILD.guild_id) |
| domain | Normalized lowercase domain name blocked by the Local Filter | String | 255 | Not Null |
| reason | Optional note explaining why the domain is blocked | String | 255 | Optional |
| created_by_user_id | Discord user identifier of the Guild Administrator who added the domain | Long | 19 | Not Null |
| created_at | Timestamp when the domain was added | DateTime | - | Not Null |

#### Constraints

- A Guild lists each blocked domain at most once (`guild_id`, `domain` are unique together).

### GLOBAL_BLOCKED_DOMAIN

Stores an Operator-managed phishing or scam domain shared across all Guilds that enable the global blocklist.

| Attribute | Description | Data Type | Length/Precision | Validation Rules |
|---|---|---|---|---|
| id | Unique identifier | Long | 19 | Primary Key, Sequence |
| domain | Normalized lowercase domain name blocked across opted-in Guilds | String | 255 | Not Null, Unique |
| reason | Optional note describing the threat category or source | String | 255 | Optional |
| enabled | Whether the global blocked domain entry is active | Boolean | 1 | Not Null |
| created_at | Timestamp when the global entry was created | DateTime | - | Not Null |
| updated_at | Timestamp when the global entry was last modified | DateTime | - | Not Null |

#### Constraints

- `updated_at` must be greater than or equal to `created_at`.

### MODERATION_RULE

Defines a natural-language Moderation Rule evaluated by the Decision Engine for a specific Guild.

| Attribute | Description | Data Type | Length/Precision | Validation Rules |
|---|---|---|---|---|
| id | Unique identifier | Long | 19 | Primary Key, Sequence |
| guild_id | Guild owning the Moderation Rule | Long | 19 | Not Null, Foreign Key (GUILD.guild_id) |
| code | Short unique rule identifier within the Guild | String | 50 | Not Null |
| description | Natural-language rule criteria evaluated by the Decision Engine | String | 500 | Not Null |
| notification_template | Deterministic direct-message template sent to a Guild Member when this rule triggers an Enforcement Action | String | 500 | Optional |
| enabled | Whether the Moderation Rule is currently evaluated | Boolean | 1 | Not Null |
| created_at | Timestamp when the Moderation Rule was created | DateTime | - | Not Null |
| updated_at | Timestamp when the Moderation Rule was last modified | DateTime | - | Not Null |

#### Constraints

- Rule codes are unique within a Guild (`guild_id`, `code` are unique together).
- Active Moderation Rules for a single Guild must not exceed the configured count and total character caps (default 10 rules and 2,500 characters).
- `updated_at` must be greater than or equal to `created_at`.

### ESCALATION_STEP

Configures one progressive Enforcement Action step on a Guild's escalation ladder based on active Violation Record count.

| Attribute | Description | Data Type | Length/Precision | Validation Rules |
|---|---|---|---|---|
| id | Unique identifier | Long | 19 | Primary Key, Sequence |
| guild_id | Guild owning the escalation step | Long | 19 | Not Null, Foreign Key (GUILD.guild_id) |
| violation_count_threshold | Minimum count of active Enforced Violation Records within the Guild retention period that triggers this step | Integer | 10 | Not Null, Min: 1, Max: 100 |
| action_type | Enforcement Action applied at this escalation threshold | String | 30 | Not Null, Values: Warn, Delete, Timeout, Kick, Ban, ManualReview |
| delete_message | Whether the offending Discord message is deleted as part of this step | Boolean | 1 | Not Null |
| timeout_duration_minutes | Timeout duration in minutes when `action_type` is `Timeout` | Integer | 10 | Optional, Min: 1, Max: 40320 |
| notify_member | Whether a templated direct message is sent to the Guild Member | Boolean | 1 | Not Null |

#### Constraints

- Escalation thresholds are unique within a Guild (`guild_id`, `violation_count_threshold` are unique together).
- `timeout_duration_minutes` must be present when `action_type` is `Timeout` and empty for all other values of `action_type`.

### VIOLATION_RECORD

Persists an audit record for a flagged, Shadow Mode, or enforced message in a Guild until its retention expiry.

| Attribute | Description | Data Type | Length/Precision | Validation Rules |
|---|---|---|---|---|
| id | Unique identifier | Long | 19 | Primary Key, Sequence |
| guild_id | Guild where the violation occurred | Long | 19 | Not Null, Foreign Key (GUILD.guild_id) |
| moderation_rule_id | Custom Moderation Rule that triggered this record, if applicable | Long | 19 | Optional, Foreign Key (MODERATION_RULE.id) |
| channel_id | Discord channel identifier where the message was posted or edited | Long | 19 | Not Null |
| message_id | Discord message identifier of the evaluated message | Long | 19 | Not Null |
| author_user_id | Discord user identifier of the Guild Member who sent the message | Long | 19 | Not Null |
| message_excerpt | Truncated excerpt of the flagged or enforced message content | String | 500 | Not Null |
| detection_source | Pipeline component that detected the violation | String | 30 | Not Null, Values: LocalFilter, DecisionEngine, MediaClassifier |
| violation_category | Classification label reported for the violation | String | 50 | Not Null |
| confidence_score | Calibrated probability score returned by AI evaluation | Decimal | 5,4 | Optional, Min: 0, Max: 1 |
| confidence_zone | Confidence Zone or deterministic routing outcome | String | 20 | Not Null, Values: High, Uncertain, Deterministic |
| status | Current moderation review and enforcement lifecycle state | String | 20 | Not Null, Values: PendingReview, Enforced, Pardoned, ShadowLogged |
| applied_action | Enforcement Action executed for this record, if any | String | 30 | Optional, Values: Warn, Delete, Timeout, Kick, Ban, ManualReview |
| moderation_log_message_id | Discord message identifier of the corresponding Moderation Log post | Long | 19 | Optional |
| reviewed_by_user_id | Discord user identifier of the Guild Moderator who approved or pardoned the record | Long | 19 | Optional |
| reviewed_at | Timestamp when a Guild Moderator reviewed the record | DateTime | - | Optional |
| created_at | Timestamp when the Violation Record was created | DateTime | - | Not Null |
| expires_at | Timestamp when the Violation Record becomes eligible for automatic purging | DateTime | - | Not Null |

#### Constraints

- `expires_at` must be after `created_at`.
- `reviewed_by_user_id` and `reviewed_at` must both be present or both be empty.
- `confidence_score` must be present when `detection_source` is `DecisionEngine` or `MediaClassifier` and empty when `detection_source` is `LocalFilter`.
- `applied_action` must be present when `status` is `Enforced` and empty when `status` is `PendingReview` or `ShadowLogged`.
- If `moderation_rule_id` is set, the referenced `MODERATION_RULE` must belong to the same `guild_id`.

### GUILD_EXCEPTION

Stores a capped, moderator-approved anonymized phrasing example created from a Pardon and supplied to future Decision Engine evaluations for a Guild.

| Attribute | Description | Data Type | Length/Precision | Validation Rules |
|---|---|---|---|---|
| id | Unique identifier | Long | 19 | Primary Key, Sequence |
| guild_id | Guild owning the exception example | Long | 19 | Not Null, Foreign Key (GUILD.guild_id) |
| source_violation_record_id | Originating Violation Record, cleared if that record is purged after retention expiry | Long | 19 | Optional, Unique, Foreign Key (VIOLATION_RECORD.id) |
| example_text | Anonymized phrasing example accepted in the Guild without author identity | String | 300 | Not Null |
| rationale | Optional Guild Moderator explanation for why the phrasing is acceptable | String | 255 | Optional |
| created_by_user_id | Discord user identifier of the Guild Moderator who recorded the exception | Long | 19 | Not Null |
| created_at | Timestamp when the exception was created | DateTime | - | Not Null |

#### Constraints

- Active Guild Exceptions for a single Guild must not exceed the configured count and total character caps (default 20 exceptions and 2,000 characters).
- If `source_violation_record_id` is set, the referenced `VIOLATION_RECORD` must belong to the same `guild_id`.
