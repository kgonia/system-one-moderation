package org.systemonemoderation.domain.model;

import java.time.OffsetDateTime;

public record GlobalBlockedDomain(
        Long id,
        String domain,
        String reason,
        boolean enabled,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt
) {
}
