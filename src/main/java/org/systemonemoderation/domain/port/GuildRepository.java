package org.systemonemoderation.domain.port;

import org.systemonemoderation.domain.model.GuildConfig;

import java.util.Optional;

public interface GuildRepository {
    Optional<GuildConfig> findByGuildId(long guildId);
    GuildConfig upsert(GuildConfig config);
}
