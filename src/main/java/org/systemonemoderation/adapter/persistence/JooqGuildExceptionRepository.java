package org.systemonemoderation.adapter.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.systemonemoderation.adapter.persistence.SchemaTables.GuildExceptionTable;
import org.systemonemoderation.domain.model.GuildException;
import org.systemonemoderation.domain.port.GuildExceptionRepository;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

@ApplicationScoped
public class JooqGuildExceptionRepository implements GuildExceptionRepository {

    private final DSLContext dsl;

    @Inject
    public JooqGuildExceptionRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Override
    public List<GuildException> findByGuildId(long guildId) {
        return dsl.selectFrom(GuildExceptionTable.TABLE)
                .where(GuildExceptionTable.GUILD_ID.eq(guildId))
                .orderBy(GuildExceptionTable.CREATED_AT.asc(), GuildExceptionTable.ID.asc())
                .fetch(this::map);
    }

    @Override
    public Optional<GuildException> findByGuildAndId(long guildId, long id) {
        return dsl.selectFrom(GuildExceptionTable.TABLE)
                .where(GuildExceptionTable.GUILD_ID.eq(guildId)
                        .and(GuildExceptionTable.ID.eq(id)))
                .fetchOptional(this::map);
    }

    // UC-007 BR-004: Prevent creating duplicate Guild Exceptions from the same Violation Record.
    @Override
    public boolean existsBySourceViolationRecordId(long sourceViolationRecordId) {
        return dsl.fetchExists(
                dsl.selectOne().from(GuildExceptionTable.TABLE)
                        .where(GuildExceptionTable.SOURCE_VIOLATION_RECORD_ID.eq(sourceViolationRecordId))
        );
    }

    // UC-007 BR-001: Store anonymized Guild Exception without author_user_id.
    @Override
    public GuildException insert(GuildException exception) {
        OffsetDateTime createdAt = exception.createdAt() != null
                ? exception.createdAt()
                : OffsetDateTime.now(ZoneOffset.UTC);
        Record record = dsl.insertInto(GuildExceptionTable.TABLE)
                .set(GuildExceptionTable.GUILD_ID, exception.guildId())
                .set(GuildExceptionTable.SOURCE_VIOLATION_RECORD_ID, exception.sourceViolationRecordId())
                .set(GuildExceptionTable.EXAMPLE_TEXT, exception.exampleText())
                .set(GuildExceptionTable.RATIONALE, exception.rationale())
                .set(GuildExceptionTable.CREATED_BY_USER_ID, exception.createdByUserId())
                .set(GuildExceptionTable.CREATED_AT, createdAt)
                .returning(GuildExceptionTable.ALL_FIELDS)
                .fetchOne();
        return map(record);
    }

    @Override
    public boolean deleteByGuildAndId(long guildId, long id) {
        int deleted = dsl.deleteFrom(GuildExceptionTable.TABLE)
                .where(GuildExceptionTable.GUILD_ID.eq(guildId)
                        .and(GuildExceptionTable.ID.eq(id)))
                .execute();
        return deleted > 0;
    }

    private GuildException map(Record r) {
        return new GuildException(
                r.get(GuildExceptionTable.ID),
                r.get(GuildExceptionTable.GUILD_ID),
                r.get(GuildExceptionTable.SOURCE_VIOLATION_RECORD_ID),
                r.get(GuildExceptionTable.EXAMPLE_TEXT),
                r.get(GuildExceptionTable.RATIONALE),
                r.get(GuildExceptionTable.CREATED_BY_USER_ID),
                r.get(GuildExceptionTable.CREATED_AT)
        );
    }
}
