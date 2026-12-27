package org.systemonemoderation.domain.model;

import java.time.OffsetDateTime;

public record GuildException(
        Long id,
        long guildId,
        Long sourceViolationRecordId,
        String exampleText,
        String rationale,
        long createdByUserId,
        OffsetDateTime createdAt
) {
}
