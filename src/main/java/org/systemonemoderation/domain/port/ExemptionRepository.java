package org.systemonemoderation.domain.port;

import org.systemonemoderation.domain.model.Exemption;
import org.systemonemoderation.domain.model.ExemptionTargetType;

import java.util.List;
import java.util.Optional;

public interface ExemptionRepository {
    List<Exemption> findByGuildId(long guildId);
    long countByGuildId(long guildId);
    Optional<Exemption> findByGuildAndTarget(long guildId, ExemptionTargetType targetType, long targetId);
    Exemption insert(Exemption exemption);
    boolean deleteByGuildAndTarget(long guildId, ExemptionTargetType targetType, long targetId);
}
