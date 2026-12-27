package org.systemonemoderation.domain.port;

import org.systemonemoderation.domain.model.ModerationRule;

import java.util.List;
import java.util.Optional;

public interface ModerationRuleRepository {
    List<ModerationRule> findByGuildId(long guildId);
    List<ModerationRule> findEnabledByGuildId(long guildId);
    Optional<ModerationRule> findByGuildAndCode(long guildId, String code);
    Optional<ModerationRule> findByGuildAndId(long guildId, long id);
    ModerationRule insert(ModerationRule rule);
    ModerationRule update(ModerationRule rule);
    boolean deleteByGuildAndCode(long guildId, String code);
}
