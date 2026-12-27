package org.systemonemoderation.adapter.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.systemonemoderation.adapter.persistence.SchemaTables.GuildTable;
import org.systemonemoderation.domain.model.GuildConfig;
import org.systemonemoderation.domain.port.GuildRepository;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;

@ApplicationScoped
public class JooqGuildRepository implements GuildRepository {

    private final DSLContext dsl;

    @Inject
    public JooqGuildRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    // UC-001 BR-003: Scope Guild configuration lookups exclusively to guild_id.
    @Override
    public Optional<GuildConfig> findByGuildId(long guildId) {
        return dsl.selectFrom(GuildTable.TABLE)
                .where(GuildTable.GUILD_ID.eq(guildId))
                .fetchOptional(this::map);
    }

    // UC-004 BR-002: Persist validated Guild configuration scoped to guild_id.
    @Override
    public GuildConfig upsert(GuildConfig config) {
        config.validate();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        OffsetDateTime createdAt = config.createdAt() != null ? config.createdAt() : now;
        Record record = dsl.insertInto(GuildTable.TABLE)
                .set(GuildTable.GUILD_ID, config.guildId())
                .set(GuildTable.MODERATION_LOG_CHANNEL_ID, config.moderationLogChannelId())
                .set(GuildTable.SHADOW_MODE_ENABLED, config.shadowModeEnabled())
                .set(GuildTable.USE_GLOBAL_BLOCKLIST, config.useGlobalBlocklist())
                .set(GuildTable.HIGH_CONFIDENCE_THRESHOLD, config.highConfidenceThreshold())
                .set(GuildTable.UNCERTAIN_CONFIDENCE_THRESHOLD, config.uncertainConfidenceThreshold())
                .set(GuildTable.MAX_CONCURRENT_AI_REQUESTS, config.maxConcurrentAiRequests())
                .set(GuildTable.FLOOD_MAX_MESSAGES, config.floodMaxMessages())
                .set(GuildTable.FLOOD_WINDOW_SECONDS, config.floodWindowSeconds())
                .set(GuildTable.MAX_MENTIONS_PER_MESSAGE, config.maxMentionsPerMessage())
                .set(GuildTable.RETENTION_DAYS, config.retentionDays())
                .set(GuildTable.CREATED_AT, createdAt)
                .set(GuildTable.UPDATED_AT, now)
                .onConflict(GuildTable.GUILD_ID)
                .doUpdate()
                .set(GuildTable.MODERATION_LOG_CHANNEL_ID, config.moderationLogChannelId())
                .set(GuildTable.SHADOW_MODE_ENABLED, config.shadowModeEnabled())
                .set(GuildTable.USE_GLOBAL_BLOCKLIST, config.useGlobalBlocklist())
                .set(GuildTable.HIGH_CONFIDENCE_THRESHOLD, config.highConfidenceThreshold())
                .set(GuildTable.UNCERTAIN_CONFIDENCE_THRESHOLD, config.uncertainConfidenceThreshold())
                .set(GuildTable.MAX_CONCURRENT_AI_REQUESTS, config.maxConcurrentAiRequests())
                .set(GuildTable.FLOOD_MAX_MESSAGES, config.floodMaxMessages())
                .set(GuildTable.FLOOD_WINDOW_SECONDS, config.floodWindowSeconds())
                .set(GuildTable.MAX_MENTIONS_PER_MESSAGE, config.maxMentionsPerMessage())
                .set(GuildTable.RETENTION_DAYS, config.retentionDays())
                .set(GuildTable.UPDATED_AT, now)
                .returning(GuildTable.ALL_FIELDS)
                .fetchOne();
        return map(record);
    }

    private GuildConfig map(Record r) {
        return new GuildConfig(
                r.get(GuildTable.GUILD_ID),
                r.get(GuildTable.MODERATION_LOG_CHANNEL_ID),
                Boolean.TRUE.equals(r.get(GuildTable.SHADOW_MODE_ENABLED)),
                Boolean.TRUE.equals(r.get(GuildTable.USE_GLOBAL_BLOCKLIST)),
                r.get(GuildTable.HIGH_CONFIDENCE_THRESHOLD),
                r.get(GuildTable.UNCERTAIN_CONFIDENCE_THRESHOLD),
                r.get(GuildTable.MAX_CONCURRENT_AI_REQUESTS),
                r.get(GuildTable.FLOOD_MAX_MESSAGES),
                r.get(GuildTable.FLOOD_WINDOW_SECONDS),
                r.get(GuildTable.MAX_MENTIONS_PER_MESSAGE),
                r.get(GuildTable.RETENTION_DAYS),
                r.get(GuildTable.CREATED_AT),
                r.get(GuildTable.UPDATED_AT)
        );
    }
}
