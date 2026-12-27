package org.systemonemoderation.domain.model;

import java.time.OffsetDateTime;

public record Exemption(
        Long id,
        long guildId,
        ExemptionTargetType targetType,
        long targetId,
        long createdByUserId,
        OffsetDateTime createdAt
) {
}
