package org.systemonemoderation.domain.port;

import org.systemonemoderation.domain.model.EscalationStep;
import org.systemonemoderation.domain.model.ExemptionTargetType;
import org.systemonemoderation.domain.model.ViolationRecord;

import java.util.Optional;

public interface DiscordModerationPort {

    record TargetLookupResult(boolean valid, boolean selfBot, String displayLabel) {
    }

    boolean hasGuildAdminPrivilege(long guildId, long userId);

    boolean hasGuildModeratorPrivilege(long guildId, long userId);

    TargetLookupResult lookupExemptionTarget(long guildId, ExemptionTargetType targetType, long targetId);

    String resolveChannelLabel(long guildId, long channelId);

    boolean isValidGuildTextChannel(long guildId, long channelId);

    boolean deleteMessage(long guildId, long channelId, long messageId);

    boolean executeMemberAction(long guildId, long userId, EscalationStep step, String reason);

    boolean liftTimeout(long guildId, long userId);

    boolean sendDirectMessage(long userId, String message);

    Optional<Long> postModerationLog(
            long guildId,
            long moderationLogChannelId,
            ViolationRecord record,
            boolean includeApproveButton,
            boolean includePardonButton,
            String note
    );

    boolean updateModerationLog(
            long guildId,
            long moderationLogChannelId,
            long moderationLogMessageId,
            ViolationRecord record,
            boolean offerSaveExceptionButton,
            String note
    );
}
