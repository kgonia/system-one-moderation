package org.systemonemoderation.domain.model;

import java.time.Instant;

// ADR-004: Lightweight immutable excerpt stored in volatile RAM (never raw JDA Message objects).
public record BufferedMessage(
        long messageId,
        long authorUserId,
        String authorLabel,
        String excerpt,
        Long replyToMessageId,
        Instant timestamp
) {
    public int approximateWeightBytes() {
        int chars = (authorLabel == null ? 0 : authorLabel.length())
                + (excerpt == null ? 0 : excerpt.length());
        return 256 + (chars * 2);
    }
}
