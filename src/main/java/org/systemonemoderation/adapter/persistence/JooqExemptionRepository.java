package org.systemonemoderation.adapter.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.systemonemoderation.adapter.persistence.SchemaTables.ExemptionTable;
import org.systemonemoderation.domain.model.Exemption;
import org.systemonemoderation.domain.model.ExemptionTargetType;
import org.systemonemoderation.domain.port.ExemptionRepository;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

@ApplicationScoped
public class JooqExemptionRepository implements ExemptionRepository {

    private final DSLContext dsl;

    @Inject
    public JooqExemptionRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    // UC-001 BR-003: Retrieve Exemptions strictly scoped to guild_id.
    @Override
    public List<Exemption> findByGuildId(long guildId) {
        return dsl.selectFrom(ExemptionTable.TABLE)
                .where(ExemptionTable.GUILD_ID.eq(guildId))
                .orderBy(ExemptionTable.CREATED_AT.asc(), ExemptionTable.ID.asc())
                .fetch(this::map);
    }

    // UC-001 BR-005: Count stored Exemptions for the Guild.
    @Override
    public long countByGuildId(long guildId) {
        Integer count = dsl.selectCount()
                .from(ExemptionTable.TABLE)
                .where(ExemptionTable.GUILD_ID.eq(guildId))
                .fetchOne(0, Integer.class);
        return count == null ? 0L : count;
    }

    // UC-001 BR-004: Look up an Exemption by its natural unique key (guild_id, target_type, target_id).
    @Override
    public Optional<Exemption> findByGuildAndTarget(long guildId, ExemptionTargetType targetType, long targetId) {
        return dsl.selectFrom(ExemptionTable.TABLE)
                .where(ExemptionTable.GUILD_ID.eq(guildId)
                        .and(ExemptionTable.TARGET_TYPE.eq(targetType.dbValue()))
                        .and(ExemptionTable.TARGET_ID.eq(targetId)))
                .fetchOptional(this::map);
    }

    // UC-001 BR-003: Persist a new Exemption scoped to guild_id.
    @Override
    public Exemption insert(Exemption exemption) {
        OffsetDateTime createdAt = exemption.createdAt() != null
                ? exemption.createdAt()
                : OffsetDateTime.now(ZoneOffset.UTC);
        Record record = dsl.insertInto(ExemptionTable.TABLE)
                .set(ExemptionTable.GUILD_ID, exemption.guildId())
                .set(ExemptionTable.TARGET_TYPE, exemption.targetType().dbValue())
                .set(ExemptionTable.TARGET_ID, exemption.targetId())
                .set(ExemptionTable.CREATED_BY_USER_ID, exemption.createdByUserId())
                .set(ExemptionTable.CREATED_AT, createdAt)
                .returning(ExemptionTable.ALL_FIELDS)
                .fetchOne();
        return map(record);
    }

    // UC-001 BR-003: Delete an Exemption strictly scoped to guild_id, target_type, and target_id.
    @Override
    public boolean deleteByGuildAndTarget(long guildId, ExemptionTargetType targetType, long targetId) {
        int deleted = dsl.deleteFrom(ExemptionTable.TABLE)
                .where(ExemptionTable.GUILD_ID.eq(guildId)
                        .and(ExemptionTable.TARGET_TYPE.eq(targetType.dbValue()))
                        .and(ExemptionTable.TARGET_ID.eq(targetId)))
                .execute();
        return deleted > 0;
    }

    private Exemption map(Record r) {
        return new Exemption(
                r.get(ExemptionTable.ID),
                r.get(ExemptionTable.GUILD_ID),
                ExemptionTargetType.fromDbValue(r.get(ExemptionTable.TARGET_TYPE)),
                r.get(ExemptionTable.TARGET_ID),
                r.get(ExemptionTable.CREATED_BY_USER_ID),
                r.get(ExemptionTable.CREATED_AT)
        );
    }
}
