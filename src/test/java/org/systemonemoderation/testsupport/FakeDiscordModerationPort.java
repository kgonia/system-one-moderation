package org.systemonemoderation.testsupport;

import io.quarkus.test.Mock;
import jakarta.enterprise.context.ApplicationScoped;
import org.systemonemoderation.domain.model.EscalationStep;
import org.systemonemoderation.domain.model.ExemptionTargetType;
import org.systemonemoderation.domain.model.ViolationRecord;
import org.systemonemoderation.domain.policy.ChannelLabelFormatter;
import org.systemonemoderation.domain.port.DiscordModerationPort;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Reusable in-process fake for DiscordModerationPort so no test contacts real Discord.
 */
@Mock
@ApplicationScoped
public class FakeDiscordModerationPort implements DiscordModerationPort {

    private record GuildUser(long guildId, long userId) {
    }

    private record GuildTarget(long guildId, ExemptionTargetType type, long targetId) {
    }

    private final Set<GuildUser> admins = ConcurrentHashMap.newKeySet();
    private final Set<GuildUser> moderators = ConcurrentHashMap.newKeySet();
    private final Map<GuildTarget, TargetLookupResult> targets = new ConcurrentHashMap<>();
    private final Map<Long, String> channelNames = new ConcurrentHashMap<>();

    private volatile RuntimeException nextAuthFailure;
    private volatile RuntimeException nextLookupFailure;

    public void reset() {
        admins.clear();
        moderators.clear();
        targets.clear();
        channelNames.clear();
        nextAuthFailure = null;
        nextLookupFailure = null;
    }

    public void grantAdmin(long guildId, long userId) {
        admins.add(new GuildUser(guildId, userId));
    }

    public void grantModerator(long guildId, long userId) {
        moderators.add(new GuildUser(guildId, userId));
    }

    public void registerTarget(long guildId, ExemptionTargetType type, long targetId, TargetLookupResult result) {
        targets.put(new GuildTarget(guildId, type, targetId), result);
    }

    public void registerChannelName(long channelId, String rawName) {
        if (rawName == null) {
            channelNames.remove(channelId);
        } else {
            channelNames.put(channelId, rawName);
        }
    }

    public void failNextAuthWith(RuntimeException exception) {
        this.nextAuthFailure = exception;
    }

    public void failNextLookupWith(RuntimeException exception) {
        this.nextLookupFailure = exception;
    }

    @Override
    public boolean hasGuildAdminPrivilege(long guildId, long userId) {
        RuntimeException failure = nextAuthFailure;
        if (failure != null) {
            nextAuthFailure = null;
            throw failure;
        }
        return admins.contains(new GuildUser(guildId, userId));
    }

    @Override
    public boolean hasGuildModeratorPrivilege(long guildId, long userId) {
        RuntimeException failure = nextAuthFailure;
        if (failure != null) {
            nextAuthFailure = null;
            throw failure;
        }
        return moderators.contains(new GuildUser(guildId, userId))
                || admins.contains(new GuildUser(guildId, userId));
    }

    @Override
    public TargetLookupResult lookupExemptionTarget(long guildId, ExemptionTargetType targetType, long targetId) {
        RuntimeException failure = nextLookupFailure;
        if (failure != null) {
            nextLookupFailure = null;
            throw failure;
        }
        TargetLookupResult explicit = targets.get(new GuildTarget(guildId, targetType, targetId));
        if (explicit != null) {
            return explicit;
        }
        if (targetType == ExemptionTargetType.CHANNEL) {
            // Mirrors JdaDiscordModerationAdapter + UC-001 BR-006: withheld/obfuscated private channel fallback.
            String rawName = channelNames.get(targetId);
            return new TargetLookupResult(true, false, ChannelLabelFormatter.formatChannelLabel(targetId, rawName));
        }
        return new TargetLookupResult(false, false, "Unknown (" + targetId + ")");
    }

    @Override
    public String resolveChannelLabel(long guildId, long channelId) {
        return ChannelLabelFormatter.formatChannelLabel(channelId, channelNames.get(channelId));
    }

    @Override
    public boolean isValidGuildTextChannel(long guildId, long channelId) {
        return true;
    }

    @Override
    public boolean deleteMessage(long guildId, long channelId, long messageId) {
        return true;
    }

    @Override
    public boolean executeMemberAction(long guildId, long userId, EscalationStep step, String reason) {
        return true;
    }

    @Override
    public boolean liftTimeout(long guildId, long userId) {
        return true;
    }

    @Override
    public boolean sendDirectMessage(long userId, String message) {
        return true;
    }

    @Override
    public Optional<Long> postModerationLog(
            long guildId,
            long moderationLogChannelId,
            ViolationRecord record,
            boolean includeApproveButton,
            boolean includePardonButton,
            String note
    ) {
        return Optional.of(900_000L + (record.id() == null ? 0L : record.id()));
    }

    @Override
    public boolean updateModerationLog(
            long guildId,
            long moderationLogChannelId,
            long moderationLogMessageId,
            ViolationRecord record,
            boolean offerSaveExceptionButton,
            String note
    ) {
        return true;
    }
}
