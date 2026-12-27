package org.systemonemoderation.adapter.persistence;

import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;
import org.jooq.impl.DSL;
import org.jooq.impl.SQLDataType;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

/**
 * Type-safe jOOQ schema descriptors matching V1__init_schema.sql and docs/entity_model.md.
 */
final class SchemaTables {

    private SchemaTables() {
    }

    static final class GuildTable {
        static final Table<Record> TABLE = DSL.table(DSL.name("guild"));
        static final Field<Long> GUILD_ID = DSL.field(DSL.name("guild_id"), SQLDataType.BIGINT);
        static final Field<Long> MODERATION_LOG_CHANNEL_ID = DSL.field(DSL.name("moderation_log_channel_id"), SQLDataType.BIGINT);
        static final Field<Boolean> SHADOW_MODE_ENABLED = DSL.field(DSL.name("shadow_mode_enabled"), SQLDataType.BOOLEAN);
        static final Field<Boolean> USE_GLOBAL_BLOCKLIST = DSL.field(DSL.name("use_global_blocklist"), SQLDataType.BOOLEAN);
        static final Field<BigDecimal> HIGH_CONFIDENCE_THRESHOLD = DSL.field(DSL.name("high_confidence_threshold"), SQLDataType.DECIMAL(5, 4));
        static final Field<BigDecimal> UNCERTAIN_CONFIDENCE_THRESHOLD = DSL.field(DSL.name("uncertain_confidence_threshold"), SQLDataType.DECIMAL(5, 4));
        static final Field<Integer> MAX_CONCURRENT_AI_REQUESTS = DSL.field(DSL.name("max_concurrent_ai_requests"), SQLDataType.INTEGER);
        static final Field<Integer> FLOOD_MAX_MESSAGES = DSL.field(DSL.name("flood_max_messages"), SQLDataType.INTEGER);
        static final Field<Integer> FLOOD_WINDOW_SECONDS = DSL.field(DSL.name("flood_window_seconds"), SQLDataType.INTEGER);
        static final Field<Integer> MAX_MENTIONS_PER_MESSAGE = DSL.field(DSL.name("max_mentions_per_message"), SQLDataType.INTEGER);
        static final Field<Integer> RETENTION_DAYS = DSL.field(DSL.name("retention_days"), SQLDataType.INTEGER);
        static final Field<OffsetDateTime> CREATED_AT = DSL.field(DSL.name("created_at"), SQLDataType.OFFSETDATETIME);
        static final Field<OffsetDateTime> UPDATED_AT = DSL.field(DSL.name("updated_at"), SQLDataType.OFFSETDATETIME);
        static final Field<?>[] ALL_FIELDS = {
                GUILD_ID, MODERATION_LOG_CHANNEL_ID, SHADOW_MODE_ENABLED, USE_GLOBAL_BLOCKLIST,
                HIGH_CONFIDENCE_THRESHOLD, UNCERTAIN_CONFIDENCE_THRESHOLD, MAX_CONCURRENT_AI_REQUESTS,
                FLOOD_MAX_MESSAGES, FLOOD_WINDOW_SECONDS, MAX_MENTIONS_PER_MESSAGE, RETENTION_DAYS,
                CREATED_AT, UPDATED_AT
        };
    }

    static final class ExemptionTable {
        static final Table<Record> TABLE = DSL.table(DSL.name("exemption"));
        static final Field<Long> ID = DSL.field(DSL.name("id"), SQLDataType.BIGINT);
        static final Field<Long> GUILD_ID = DSL.field(DSL.name("guild_id"), SQLDataType.BIGINT);
        static final Field<String> TARGET_TYPE = DSL.field(DSL.name("target_type"), SQLDataType.VARCHAR(20));
        static final Field<Long> TARGET_ID = DSL.field(DSL.name("target_id"), SQLDataType.BIGINT);
        static final Field<Long> CREATED_BY_USER_ID = DSL.field(DSL.name("created_by_user_id"), SQLDataType.BIGINT);
        static final Field<OffsetDateTime> CREATED_AT = DSL.field(DSL.name("created_at"), SQLDataType.OFFSETDATETIME);
        static final Field<?>[] ALL_FIELDS = {
                ID, GUILD_ID, TARGET_TYPE, TARGET_ID, CREATED_BY_USER_ID, CREATED_AT
        };
    }

    static final class BlockedDomainTable {
        static final Table<Record> TABLE = DSL.table(DSL.name("blocked_domain"));
        static final Field<Long> ID = DSL.field(DSL.name("id"), SQLDataType.BIGINT);
        static final Field<Long> GUILD_ID = DSL.field(DSL.name("guild_id"), SQLDataType.BIGINT);
        static final Field<String> DOMAIN = DSL.field(DSL.name("domain"), SQLDataType.VARCHAR(255));
        static final Field<String> REASON = DSL.field(DSL.name("reason"), SQLDataType.VARCHAR(255));
        static final Field<Long> CREATED_BY_USER_ID = DSL.field(DSL.name("created_by_user_id"), SQLDataType.BIGINT);
        static final Field<OffsetDateTime> CREATED_AT = DSL.field(DSL.name("created_at"), SQLDataType.OFFSETDATETIME);
        static final Field<?>[] ALL_FIELDS = {
                ID, GUILD_ID, DOMAIN, REASON, CREATED_BY_USER_ID, CREATED_AT
        };
    }

    static final class GlobalBlockedDomainTable {
        static final Table<Record> TABLE = DSL.table(DSL.name("global_blocked_domain"));
        static final Field<Long> ID = DSL.field(DSL.name("id"), SQLDataType.BIGINT);
        static final Field<String> DOMAIN = DSL.field(DSL.name("domain"), SQLDataType.VARCHAR(255));
        static final Field<String> REASON = DSL.field(DSL.name("reason"), SQLDataType.VARCHAR(255));
        static final Field<Boolean> ENABLED = DSL.field(DSL.name("enabled"), SQLDataType.BOOLEAN);
        static final Field<OffsetDateTime> CREATED_AT = DSL.field(DSL.name("created_at"), SQLDataType.OFFSETDATETIME);
        static final Field<OffsetDateTime> UPDATED_AT = DSL.field(DSL.name("updated_at"), SQLDataType.OFFSETDATETIME);
        static final Field<?>[] ALL_FIELDS = {
                ID, DOMAIN, REASON, ENABLED, CREATED_AT, UPDATED_AT
        };
    }

    static final class ModerationRuleTable {
        static final Table<Record> TABLE = DSL.table(DSL.name("moderation_rule"));
        static final Field<Long> ID = DSL.field(DSL.name("id"), SQLDataType.BIGINT);
        static final Field<Long> GUILD_ID = DSL.field(DSL.name("guild_id"), SQLDataType.BIGINT);
        static final Field<String> CODE = DSL.field(DSL.name("code"), SQLDataType.VARCHAR(50));
        static final Field<String> DESCRIPTION = DSL.field(DSL.name("description"), SQLDataType.VARCHAR(500));
        static final Field<String> NOTIFICATION_TEMPLATE = DSL.field(DSL.name("notification_template"), SQLDataType.VARCHAR(500));
        static final Field<Boolean> ENABLED = DSL.field(DSL.name("enabled"), SQLDataType.BOOLEAN);
        static final Field<OffsetDateTime> CREATED_AT = DSL.field(DSL.name("created_at"), SQLDataType.OFFSETDATETIME);
        static final Field<OffsetDateTime> UPDATED_AT = DSL.field(DSL.name("updated_at"), SQLDataType.OFFSETDATETIME);
        static final Field<?>[] ALL_FIELDS = {
                ID, GUILD_ID, CODE, DESCRIPTION, NOTIFICATION_TEMPLATE, ENABLED, CREATED_AT, UPDATED_AT
        };
    }

    static final class EscalationStepTable {
        static final Table<Record> TABLE = DSL.table(DSL.name("escalation_step"));
        static final Field<Long> ID = DSL.field(DSL.name("id"), SQLDataType.BIGINT);
        static final Field<Long> GUILD_ID = DSL.field(DSL.name("guild_id"), SQLDataType.BIGINT);
        static final Field<Integer> VIOLATION_COUNT_THRESHOLD = DSL.field(DSL.name("violation_count_threshold"), SQLDataType.INTEGER);
        static final Field<String> ACTION_TYPE = DSL.field(DSL.name("action_type"), SQLDataType.VARCHAR(30));
        static final Field<Boolean> DELETE_MESSAGE = DSL.field(DSL.name("delete_message"), SQLDataType.BOOLEAN);
        static final Field<Integer> TIMEOUT_DURATION_MINUTES = DSL.field(DSL.name("timeout_duration_minutes"), SQLDataType.INTEGER);
        static final Field<Boolean> NOTIFY_MEMBER = DSL.field(DSL.name("notify_member"), SQLDataType.BOOLEAN);
        static final Field<?>[] ALL_FIELDS = {
                ID, GUILD_ID, VIOLATION_COUNT_THRESHOLD, ACTION_TYPE, DELETE_MESSAGE,
                TIMEOUT_DURATION_MINUTES, NOTIFY_MEMBER
        };
    }

    static final class ViolationRecordTable {
        static final Table<Record> TABLE = DSL.table(DSL.name("violation_record"));
        static final Field<Long> ID = DSL.field(DSL.name("id"), SQLDataType.BIGINT);
        static final Field<Long> GUILD_ID = DSL.field(DSL.name("guild_id"), SQLDataType.BIGINT);
        static final Field<Long> MODERATION_RULE_ID = DSL.field(DSL.name("moderation_rule_id"), SQLDataType.BIGINT);
        static final Field<Long> CHANNEL_ID = DSL.field(DSL.name("channel_id"), SQLDataType.BIGINT);
        static final Field<Long> MESSAGE_ID = DSL.field(DSL.name("message_id"), SQLDataType.BIGINT);
        static final Field<Long> AUTHOR_USER_ID = DSL.field(DSL.name("author_user_id"), SQLDataType.BIGINT);
        static final Field<String> MESSAGE_EXCERPT = DSL.field(DSL.name("message_excerpt"), SQLDataType.VARCHAR(500));
        static final Field<String> DETECTION_SOURCE = DSL.field(DSL.name("detection_source"), SQLDataType.VARCHAR(30));
        static final Field<String> VIOLATION_CATEGORY = DSL.field(DSL.name("violation_category"), SQLDataType.VARCHAR(50));
        static final Field<BigDecimal> CONFIDENCE_SCORE = DSL.field(DSL.name("confidence_score"), SQLDataType.DECIMAL(5, 4));
        static final Field<String> CONFIDENCE_ZONE = DSL.field(DSL.name("confidence_zone"), SQLDataType.VARCHAR(20));
        static final Field<String> STATUS = DSL.field(DSL.name("status"), SQLDataType.VARCHAR(20));
        static final Field<String> APPLIED_ACTION = DSL.field(DSL.name("applied_action"), SQLDataType.VARCHAR(30));
        static final Field<Long> MODERATION_LOG_MESSAGE_ID = DSL.field(DSL.name("moderation_log_message_id"), SQLDataType.BIGINT);
        static final Field<Long> REVIEWED_BY_USER_ID = DSL.field(DSL.name("reviewed_by_user_id"), SQLDataType.BIGINT);
        static final Field<OffsetDateTime> REVIEWED_AT = DSL.field(DSL.name("reviewed_at"), SQLDataType.OFFSETDATETIME);
        static final Field<OffsetDateTime> CREATED_AT = DSL.field(DSL.name("created_at"), SQLDataType.OFFSETDATETIME);
        static final Field<OffsetDateTime> EXPIRES_AT = DSL.field(DSL.name("expires_at"), SQLDataType.OFFSETDATETIME);
        static final Field<?>[] ALL_FIELDS = {
                ID, GUILD_ID, MODERATION_RULE_ID, CHANNEL_ID, MESSAGE_ID, AUTHOR_USER_ID, MESSAGE_EXCERPT,
                DETECTION_SOURCE, VIOLATION_CATEGORY, CONFIDENCE_SCORE, CONFIDENCE_ZONE, STATUS,
                APPLIED_ACTION, MODERATION_LOG_MESSAGE_ID, REVIEWED_BY_USER_ID, REVIEWED_AT, CREATED_AT, EXPIRES_AT
        };
    }

    static final class GuildExceptionTable {
        static final Table<Record> TABLE = DSL.table(DSL.name("guild_exception"));
        static final Field<Long> ID = DSL.field(DSL.name("id"), SQLDataType.BIGINT);
        static final Field<Long> GUILD_ID = DSL.field(DSL.name("guild_id"), SQLDataType.BIGINT);
        static final Field<Long> SOURCE_VIOLATION_RECORD_ID = DSL.field(DSL.name("source_violation_record_id"), SQLDataType.BIGINT);
        static final Field<String> EXAMPLE_TEXT = DSL.field(DSL.name("example_text"), SQLDataType.VARCHAR(300));
        static final Field<String> RATIONALE = DSL.field(DSL.name("rationale"), SQLDataType.VARCHAR(255));
        static final Field<Long> CREATED_BY_USER_ID = DSL.field(DSL.name("created_by_user_id"), SQLDataType.BIGINT);
        static final Field<OffsetDateTime> CREATED_AT = DSL.field(DSL.name("created_at"), SQLDataType.OFFSETDATETIME);
        static final Field<?>[] ALL_FIELDS = {
                ID, GUILD_ID, SOURCE_VIOLATION_RECORD_ID, EXAMPLE_TEXT, RATIONALE, CREATED_BY_USER_ID, CREATED_AT
        };
    }
}
