package org.systemonemoderation.domain.model;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

public record ViolationRecord(
        Long id,
        long guildId,
        Long moderationRuleId,
        long channelId,
        long messageId,
        long authorUserId,
        String messageExcerpt,
        DetectionSource detectionSource,
        String violationCategory,
        BigDecimal confidenceScore,
        ConfidenceZone confidenceZone,
        ViolationStatus status,
        ActionType appliedAction,
        Long moderationLogMessageId,
        Long reviewedByUserId,
        OffsetDateTime reviewedAt,
        OffsetDateTime createdAt,
        OffsetDateTime expiresAt
) {
}
