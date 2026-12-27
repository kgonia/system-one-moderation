package org.systemonemoderation.adapter.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.systemonemoderation.adapter.persistence.SchemaTables.GuildExceptionTable;
import org.systemonemoderation.adapter.persistence.SchemaTables.ViolationRecordTable;
import org.systemonemoderation.domain.model.ActionType;
import org.systemonemoderation.domain.model.ConfidenceZone;
import org.systemonemoderation.domain.model.DetectionSource;
import org.systemonemoderation.domain.model.ViolationRecord;
import org.systemonemoderation.domain.model.ViolationStatus;
import org.systemonemoderation.domain.port.ViolationRecordRepository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

@ApplicationScoped
public class JooqViolationRecordRepository implements ViolationRecordRepository {

    private final DSLContext dsl;

    @Inject
    public JooqViolationRecordRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    // UC-002 BR-012: Persist only flagged, Shadow Mode, or enforced Violation Records with expiry.
    @Override
    public ViolationRecord insert(ViolationRecord record) {
        Record saved = dsl.insertInto(ViolationRecordTable.TABLE)
                .set(ViolationRecordTable.GUILD_ID, record.guildId())
                .set(ViolationRecordTable.MODERATION_RULE_ID, record.moderationRuleId())
                .set(ViolationRecordTable.CHANNEL_ID, record.channelId())
                .set(ViolationRecordTable.MESSAGE_ID, record.messageId())
                .set(ViolationRecordTable.AUTHOR_USER_ID, record.authorUserId())
                .set(ViolationRecordTable.MESSAGE_EXCERPT, record.messageExcerpt())
                .set(ViolationRecordTable.DETECTION_SOURCE, record.detectionSource().dbValue())
                .set(ViolationRecordTable.VIOLATION_CATEGORY, record.violationCategory())
                .set(ViolationRecordTable.CONFIDENCE_SCORE, record.confidenceScore())
                .set(ViolationRecordTable.CONFIDENCE_ZONE, record.confidenceZone().dbValue())
                .set(ViolationRecordTable.STATUS, record.status().dbValue())
                .set(ViolationRecordTable.APPLIED_ACTION,
                        record.appliedAction() == null ? null : record.appliedAction().dbValue())
                .set(ViolationRecordTable.MODERATION_LOG_MESSAGE_ID, record.moderationLogMessageId())
                .set(ViolationRecordTable.REVIEWED_BY_USER_ID, record.reviewedByUserId())
                .set(ViolationRecordTable.REVIEWED_AT, record.reviewedAt())
                .set(ViolationRecordTable.CREATED_AT, record.createdAt())
                .set(ViolationRecordTable.EXPIRES_AT, record.expiresAt())
                .returning(ViolationRecordTable.ALL_FIELDS)
                .fetchOne();
        return map(saved);
    }

    // UC-005 BR-002: Resolve Violation Record strictly within guild_id.
    @Override
    public Optional<ViolationRecord> findByGuildAndId(long guildId, long id) {
        return dsl.selectFrom(ViolationRecordTable.TABLE)
                .where(ViolationRecordTable.GUILD_ID.eq(guildId)
                        .and(ViolationRecordTable.ID.eq(id)))
                .fetchOptional(this::map);
    }

    @Override
    public Optional<ViolationRecord> findByGuildAndLogMessageId(long guildId, long moderationLogMessageId) {
        return dsl.selectFrom(ViolationRecordTable.TABLE)
                .where(ViolationRecordTable.GUILD_ID.eq(guildId)
                        .and(ViolationRecordTable.MODERATION_LOG_MESSAGE_ID.eq(moderationLogMessageId)))
                .fetchOptional(this::map);
    }

    // UC-006 BR-001: Count non-expired Enforced Violation Records for the Guild Member within Guild.
    @Override
    public int countActiveEnforced(long guildId, long authorUserId, OffsetDateTime now) {
        Integer count = dsl.selectCount()
                .from(ViolationRecordTable.TABLE)
                .where(ViolationRecordTable.GUILD_ID.eq(guildId)
                        .and(ViolationRecordTable.AUTHOR_USER_ID.eq(authorUserId))
                        .and(ViolationRecordTable.STATUS.eq(ViolationStatus.ENFORCED.dbValue()))
                        .and(ViolationRecordTable.EXPIRES_AT.gt(now)))
                .fetchOne(0, Integer.class);
        return count == null ? 0 : count;
    }

    @Override
    public ViolationRecord updateEnforcement(
            long guildId,
            long id,
            ViolationStatus status,
            ActionType appliedAction,
            Long moderationLogMessageId
    ) {
        Record updated = dsl.update(ViolationRecordTable.TABLE)
                .set(ViolationRecordTable.STATUS, status.dbValue())
                .set(ViolationRecordTable.APPLIED_ACTION, appliedAction == null ? null : appliedAction.dbValue())
                .set(ViolationRecordTable.MODERATION_LOG_MESSAGE_ID, moderationLogMessageId)
                .where(ViolationRecordTable.GUILD_ID.eq(guildId)
                        .and(ViolationRecordTable.ID.eq(id)))
                .returning(ViolationRecordTable.ALL_FIELDS)
                .fetchOne();
        return map(updated);
    }

    // UC-005 BR-004: Persist reviewing Guild Moderator id and review timestamp together.
    @Override
    public ViolationRecord updateReview(
            long guildId,
            long id,
            ViolationStatus status,
            long reviewedByUserId,
            OffsetDateTime reviewedAt
    ) {
        Record updated = dsl.update(ViolationRecordTable.TABLE)
                .set(ViolationRecordTable.STATUS, status.dbValue())
                .set(ViolationRecordTable.REVIEWED_BY_USER_ID, reviewedByUserId)
                .set(ViolationRecordTable.REVIEWED_AT, reviewedAt)
                .where(ViolationRecordTable.GUILD_ID.eq(guildId)
                        .and(ViolationRecordTable.ID.eq(id)))
                .returning(ViolationRecordTable.ALL_FIELDS)
                .fetchOne();
        return map(updated);
    }

    // UC-009 BR-001: Select expired Violation Records regardless of status (expires_at <= now).
    // UC-009 BR-002: Detach linked Guild Exceptions before deleting expired Violation Records.
    // UC-009 BR-003: Delete expired records in bounded batches.
    @Override
    @Transactional
    public int detachAndDeleteExpiredBatch(OffsetDateTime now, int batchSize) {
        List<Long> expiredIds = dsl.select(ViolationRecordTable.ID)
                .from(ViolationRecordTable.TABLE)
                .where(ViolationRecordTable.EXPIRES_AT.le(now))
                .orderBy(ViolationRecordTable.EXPIRES_AT.asc())
                .limit(batchSize)
                .fetch(ViolationRecordTable.ID);
        if (expiredIds.isEmpty()) {
            return 0;
        }
        dsl.update(GuildExceptionTable.TABLE)
                .setNull(GuildExceptionTable.SOURCE_VIOLATION_RECORD_ID)
                .where(GuildExceptionTable.SOURCE_VIOLATION_RECORD_ID.in(expiredIds))
                .execute();
        return dsl.deleteFrom(ViolationRecordTable.TABLE)
                .where(ViolationRecordTable.ID.in(expiredIds))
                .execute();
    }

    private ViolationRecord map(Record r) {
        return new ViolationRecord(
                r.get(ViolationRecordTable.ID),
                r.get(ViolationRecordTable.GUILD_ID),
                r.get(ViolationRecordTable.MODERATION_RULE_ID),
                r.get(ViolationRecordTable.CHANNEL_ID),
                r.get(ViolationRecordTable.MESSAGE_ID),
                r.get(ViolationRecordTable.AUTHOR_USER_ID),
                r.get(ViolationRecordTable.MESSAGE_EXCERPT),
                DetectionSource.fromDbValue(r.get(ViolationRecordTable.DETECTION_SOURCE)),
                r.get(ViolationRecordTable.VIOLATION_CATEGORY),
                r.get(ViolationRecordTable.CONFIDENCE_SCORE),
                ConfidenceZone.fromDbValue(r.get(ViolationRecordTable.CONFIDENCE_ZONE)),
                ViolationStatus.fromDbValue(r.get(ViolationRecordTable.STATUS)),
                ActionType.fromDbValue(r.get(ViolationRecordTable.APPLIED_ACTION)),
                r.get(ViolationRecordTable.MODERATION_LOG_MESSAGE_ID),
                r.get(ViolationRecordTable.REVIEWED_BY_USER_ID),
                r.get(ViolationRecordTable.REVIEWED_AT),
                r.get(ViolationRecordTable.CREATED_AT),
                r.get(ViolationRecordTable.EXPIRES_AT)
        );
    }
}
