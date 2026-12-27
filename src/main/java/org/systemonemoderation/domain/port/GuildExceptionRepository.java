package org.systemonemoderation.domain.port;

import org.systemonemoderation.domain.model.GuildException;

import java.util.List;
import java.util.Optional;

public interface GuildExceptionRepository {
    List<GuildException> findByGuildId(long guildId);
    Optional<GuildException> findByGuildAndId(long guildId, long id);
    boolean existsBySourceViolationRecordId(long sourceViolationRecordId);
    GuildException insert(GuildException exception);
    boolean deleteByGuildAndId(long guildId, long id);
}
