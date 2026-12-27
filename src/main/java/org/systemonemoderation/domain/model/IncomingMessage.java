package org.systemonemoderation.domain.model;

import java.time.Instant;
import java.util.List;
import java.util.Set;

public record IncomingMessage(
        long guildId,
        long channelId,
        String rawChannelName,
        long messageId,
        long authorUserId,
        String authorLabel,
        boolean authorIsBot,
        boolean authorIsSelfBot,
        Set<Long> authorRoleIds,
        long accountTenureDays,
        long guildTenureDays,
        String content,
        int mentionCount,
        Long replyToMessageId,
        String replyToExcerpt,
        List<MediaAttachment> mediaAttachments,
        boolean edited,
        Instant occurredAt
) {
    public record MediaAttachment(
            String url,
            String contentType,
            boolean animatedGif
    ) {
    }
}
