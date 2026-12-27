package org.systemonemoderation.domain.port;

import org.systemonemoderation.domain.model.EscalationStep;

import java.util.List;

public interface EscalationStepRepository {
    List<EscalationStep> findByGuildId(long guildId);
    EscalationStep upsert(EscalationStep step);
    void insertDefaultsIfEmpty(long guildId, List<EscalationStep> defaults);
}
