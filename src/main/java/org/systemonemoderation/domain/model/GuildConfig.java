package org.systemonemoderation.domain.model;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

public record GuildConfig(
        long guildId,
        Long moderationLogChannelId,
        boolean shadowModeEnabled,
        boolean useGlobalBlocklist,
        BigDecimal highConfidenceThreshold,
        BigDecimal uncertainConfidenceThreshold,
        int maxConcurrentAiRequests,
        int floodMaxMessages,
        int floodWindowSeconds,
        int maxMentionsPerMessage,
        int retentionDays,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt
) {
    // UC-004 BR-002: Validate Confidence Zone thresholds, concurrency, flood, mention, and retention bounds.
    public void validate() {
        if (highConfidenceThreshold == null || uncertainConfidenceThreshold == null) {
            throw new IllegalArgumentException("Confidence thresholds are required");
        }
        if (uncertainConfidenceThreshold.compareTo(BigDecimal.ZERO) < 0
                || highConfidenceThreshold.compareTo(BigDecimal.ONE) > 0) {
            throw new IllegalArgumentException("Confidence thresholds must be between 0.0000 and 1.0000");
        }
        if (uncertainConfidenceThreshold.compareTo(highConfidenceThreshold) >= 0) {
            throw new IllegalArgumentException("Uncertain threshold must be strictly less than High threshold");
        }
        if (maxConcurrentAiRequests < 1 || maxConcurrentAiRequests > 50) {
            throw new IllegalArgumentException("maxConcurrentAiRequests must be between 1 and 50");
        }
        if (floodMaxMessages < 1 || floodMaxMessages > 100) {
            throw new IllegalArgumentException("floodMaxMessages must be between 1 and 100");
        }
        if (floodWindowSeconds < 1 || floodWindowSeconds > 300) {
            throw new IllegalArgumentException("floodWindowSeconds must be between 1 and 300");
        }
        if (maxMentionsPerMessage < 1 || maxMentionsPerMessage > 100) {
            throw new IllegalArgumentException("maxMentionsPerMessage must be between 1 and 100");
        }
        if (retentionDays < 1 || retentionDays > 365) {
            throw new IllegalArgumentException("retentionDays must be between 1 and 365");
        }
    }
}
