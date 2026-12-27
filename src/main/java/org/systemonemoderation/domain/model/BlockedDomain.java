package org.systemonemoderation.domain.model;

import java.time.OffsetDateTime;

public record BlockedDomain(
        Long id,
        long guildId,
        String domain,
        String reason,
        long createdByUserId,
        OffsetDateTime createdAt
) {
}
