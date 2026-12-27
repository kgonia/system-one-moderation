package org.systemonemoderation.domain.model;

import java.time.OffsetDateTime;

public record ModerationRule(
        Long id,
        long guildId,
        String code,
        String description,
        String notificationTemplate,
        boolean enabled,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt
) {
}
