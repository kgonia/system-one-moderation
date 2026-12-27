package org.systemonemoderation.adapter.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.systemonemoderation.adapter.persistence.SchemaTables.ModerationRuleTable;
import org.systemonemoderation.domain.model.ModerationRule;
import org.systemonemoderation.domain.port.ModerationRuleRepository;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

@ApplicationScoped
public class JooqModerationRuleRepository implements ModerationRuleRepository {

    private final DSLContext dsl;

    @Inject
    public JooqModerationRuleRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Override
    public List<ModerationRule> findByGuildId(long guildId) {
        return dsl.selectFrom(ModerationRuleTable.TABLE)
                .where(ModerationRuleTable.GUILD_ID.eq(guildId))
                .orderBy(ModerationRuleTable.CODE.asc())
                .fetch(this::map);
    }

    // UC-002 BR-002: Load enabled Moderation Rules strictly scoped to guild_id.
    @Override
    public List<ModerationRule> findEnabledByGuildId(long guildId) {
        return dsl.selectFrom(ModerationRuleTable.TABLE)
                .where(ModerationRuleTable.GUILD_ID.eq(guildId)
                        .and(ModerationRuleTable.ENABLED.isTrue()))
                .orderBy(ModerationRuleTable.CODE.asc())
                .fetch(this::map);
    }

    @Override
    public Optional<ModerationRule> findByGuildAndCode(long guildId, String code) {
        return dsl.selectFrom(ModerationRuleTable.TABLE)
                .where(ModerationRuleTable.GUILD_ID.eq(guildId)
                        .and(ModerationRuleTable.CODE.eq(code)))
                .fetchOptional(this::map);
    }

    @Override
    public Optional<ModerationRule> findByGuildAndId(long guildId, long id) {
        return dsl.selectFrom(ModerationRuleTable.TABLE)
                .where(ModerationRuleTable.GUILD_ID.eq(guildId)
                        .and(ModerationRuleTable.ID.eq(id)))
                .fetchOptional(this::map);
    }

    @Override
    public ModerationRule insert(ModerationRule rule) {
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        Record record = dsl.insertInto(ModerationRuleTable.TABLE)
                .set(ModerationRuleTable.GUILD_ID, rule.guildId())
                .set(ModerationRuleTable.CODE, rule.code())
                .set(ModerationRuleTable.DESCRIPTION, rule.description())
                .set(ModerationRuleTable.NOTIFICATION_TEMPLATE, rule.notificationTemplate())
                .set(ModerationRuleTable.ENABLED, rule.enabled())
                .set(ModerationRuleTable.CREATED_AT, now)
                .set(ModerationRuleTable.UPDATED_AT, now)
                .returning(ModerationRuleTable.ALL_FIELDS)
                .fetchOne();
        return map(record);
    }

    @Override
    public ModerationRule update(ModerationRule rule) {
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        Record record = dsl.update(ModerationRuleTable.TABLE)
                .set(ModerationRuleTable.DESCRIPTION, rule.description())
                .set(ModerationRuleTable.NOTIFICATION_TEMPLATE, rule.notificationTemplate())
                .set(ModerationRuleTable.ENABLED, rule.enabled())
                .set(ModerationRuleTable.UPDATED_AT, now)
                .where(ModerationRuleTable.GUILD_ID.eq(rule.guildId())
                        .and(ModerationRuleTable.CODE.eq(rule.code())))
                .returning(ModerationRuleTable.ALL_FIELDS)
                .fetchOne();
        return map(record);
    }

    // UC-008 BR-004: Deleting a rule preserves historical Violation Records via ON DELETE SET NULL.
    @Override
    public boolean deleteByGuildAndCode(long guildId, String code) {
        int deleted = dsl.deleteFrom(ModerationRuleTable.TABLE)
                .where(ModerationRuleTable.GUILD_ID.eq(guildId)
                        .and(ModerationRuleTable.CODE.eq(code)))
                .execute();
        return deleted > 0;
    }

    private ModerationRule map(Record r) {
        return new ModerationRule(
                r.get(ModerationRuleTable.ID),
                r.get(ModerationRuleTable.GUILD_ID),
                r.get(ModerationRuleTable.CODE),
                r.get(ModerationRuleTable.DESCRIPTION),
                r.get(ModerationRuleTable.NOTIFICATION_TEMPLATE),
                Boolean.TRUE.equals(r.get(ModerationRuleTable.ENABLED)),
                r.get(ModerationRuleTable.CREATED_AT),
                r.get(ModerationRuleTable.UPDATED_AT)
        );
    }
}
