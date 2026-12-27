package org.systemonemoderation.domain.port;

import org.systemonemoderation.domain.model.BlockedDomain;
import org.systemonemoderation.domain.model.GlobalBlockedDomain;

import java.util.List;
import java.util.Set;

public interface BlockedDomainRepository {
    List<BlockedDomain> findByGuildId(long guildId);
    Set<String> findEffectiveDomains(long guildId, boolean includeGlobal);
    boolean existsByGuildAndDomain(long guildId, String normalizedDomain);
    BlockedDomain insertGuildDomain(BlockedDomain domain);
    boolean deleteGuildDomain(long guildId, String normalizedDomain);
    GlobalBlockedDomain upsertGlobalDomain(String normalizedDomain, String reason, boolean enabled);
}
