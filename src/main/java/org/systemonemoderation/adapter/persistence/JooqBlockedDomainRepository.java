package org.systemonemoderation.adapter.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.systemonemoderation.adapter.persistence.SchemaTables.BlockedDomainTable;
import org.systemonemoderation.adapter.persistence.SchemaTables.GlobalBlockedDomainTable;
import org.systemonemoderation.domain.model.BlockedDomain;
import org.systemonemoderation.domain.model.GlobalBlockedDomain;
import org.systemonemoderation.domain.port.BlockedDomainRepository;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@ApplicationScoped
public class JooqBlockedDomainRepository implements BlockedDomainRepository {

    private final DSLContext dsl;

    @Inject
    public JooqBlockedDomainRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Override
    public List<BlockedDomain> findByGuildId(long guildId) {
        return dsl.selectFrom(BlockedDomainTable.TABLE)
                .where(BlockedDomainTable.GUILD_ID.eq(guildId))
                .orderBy(BlockedDomainTable.DOMAIN.asc())
                .fetch(this::mapGuildDomain);
    }

    // UC-002 BR-003: Combine Guild-specific blocked domains with enabled global domains when opted in.
    @Override
    public Set<String> findEffectiveDomains(long guildId, boolean includeGlobal) {
        Set<String> domains = new HashSet<>(dsl.select(BlockedDomainTable.DOMAIN)
                .from(BlockedDomainTable.TABLE)
                .where(BlockedDomainTable.GUILD_ID.eq(guildId))
                .fetch(BlockedDomainTable.DOMAIN));
        if (includeGlobal) {
            domains.addAll(dsl.select(GlobalBlockedDomainTable.DOMAIN)
                    .from(GlobalBlockedDomainTable.TABLE)
                    .where(GlobalBlockedDomainTable.ENABLED.isTrue())
                    .fetch(GlobalBlockedDomainTable.DOMAIN));
        }
        return domains;
    }

    @Override
    public boolean existsByGuildAndDomain(long guildId, String normalizedDomain) {
        return dsl.fetchExists(
                dsl.selectOne()
                        .from(BlockedDomainTable.TABLE)
                        .where(BlockedDomainTable.GUILD_ID.eq(guildId)
                                .and(BlockedDomainTable.DOMAIN.eq(normalizedDomain)))
        );
    }

    // UC-004 BR-005: Persist normalized Guild blocked domain scoped to guild_id.
    @Override
    public BlockedDomain insertGuildDomain(BlockedDomain domain) {
        OffsetDateTime now = domain.createdAt() != null ? domain.createdAt() : OffsetDateTime.now(ZoneOffset.UTC);
        Record record = dsl.insertInto(BlockedDomainTable.TABLE)
                .set(BlockedDomainTable.GUILD_ID, domain.guildId())
                .set(BlockedDomainTable.DOMAIN, domain.domain())
                .set(BlockedDomainTable.REASON, domain.reason())
                .set(BlockedDomainTable.CREATED_BY_USER_ID, domain.createdByUserId())
                .set(BlockedDomainTable.CREATED_AT, now)
                .returning(BlockedDomainTable.ALL_FIELDS)
                .fetchOne();
        return mapGuildDomain(record);
    }

    @Override
    public boolean deleteGuildDomain(long guildId, String normalizedDomain) {
        int deleted = dsl.deleteFrom(BlockedDomainTable.TABLE)
                .where(BlockedDomainTable.GUILD_ID.eq(guildId)
                        .and(BlockedDomainTable.DOMAIN.eq(normalizedDomain)))
                .execute();
        return deleted > 0;
    }

    // UC-003 BR-004: Upsert Operator-managed global blocked domain with uniqueness on domain.
    @Override
    public GlobalBlockedDomain upsertGlobalDomain(String normalizedDomain, String reason, boolean enabled) {
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        Record record = dsl.insertInto(GlobalBlockedDomainTable.TABLE)
                .set(GlobalBlockedDomainTable.DOMAIN, normalizedDomain)
                .set(GlobalBlockedDomainTable.REASON, reason)
                .set(GlobalBlockedDomainTable.ENABLED, enabled)
                .set(GlobalBlockedDomainTable.CREATED_AT, now)
                .set(GlobalBlockedDomainTable.UPDATED_AT, now)
                .onConflict(GlobalBlockedDomainTable.DOMAIN)
                .doUpdate()
                .set(GlobalBlockedDomainTable.REASON, reason)
                .set(GlobalBlockedDomainTable.ENABLED, enabled)
                .set(GlobalBlockedDomainTable.UPDATED_AT, now)
                .returning(GlobalBlockedDomainTable.ALL_FIELDS)
                .fetchOne();
        return new GlobalBlockedDomain(
                record.get(GlobalBlockedDomainTable.ID),
                record.get(GlobalBlockedDomainTable.DOMAIN),
                record.get(GlobalBlockedDomainTable.REASON),
                Boolean.TRUE.equals(record.get(GlobalBlockedDomainTable.ENABLED)),
                record.get(GlobalBlockedDomainTable.CREATED_AT),
                record.get(GlobalBlockedDomainTable.UPDATED_AT)
        );
    }

    private BlockedDomain mapGuildDomain(Record r) {
        return new BlockedDomain(
                r.get(BlockedDomainTable.ID),
                r.get(BlockedDomainTable.GUILD_ID),
                r.get(BlockedDomainTable.DOMAIN),
                r.get(BlockedDomainTable.REASON),
                r.get(BlockedDomainTable.CREATED_BY_USER_ID),
                r.get(BlockedDomainTable.CREATED_AT)
        );
    }
}
