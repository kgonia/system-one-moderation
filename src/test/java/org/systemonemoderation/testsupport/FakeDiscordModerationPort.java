package org.systemonemoderation.testsupport;

import io.quarkus.test.Mock;
import jakarta.enterprise.context.ApplicationScoped;
import org.systemonemoderation.domain.model.EscalationStep;
import org.systemonemoderation.domain.model.ExemptionTargetType;
import org.systemonemoderation.domain.model.ViolationRecord;
import org.systemonemoderation.domain.policy.ChannelLabelFormatter;
import org.systemonemoderation.domain.port.DiscordModerationPort;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Reusable in-process fake for DiscordModerationPort so no test contacts real Discord.
 */
@Mock
@ApplicationScoped
public class FakeDiscordModerationPort implements DiscordModerationPort {

    public record DeletedMessage(long guildId, long channelId, long messageId) {
    }

    public record ExecutedAction(long guildId, long userId, EscalationStep step, String reason) {
    }

    public record SentDirectMessage(long userId, String message) {
    }

    public record PostedLog(
            long guildId,
            long channelId,
            ViolationRecord record,
            boolean includeApproveButton,
            boolean includePardonButton,
            String note
    ) {
    }

    public record UpdatedLog(
            long guildId,
            long channelId,
            long moderationLogMessageId,
            ViolationRecord record,
            boolean offerSaveExceptionButton,
            String note
    ) {
    }

    public record LiftedTimeout(long guildId, long userId) {
    }

    private record GuildUser(long guildId, long userId) {
    }

    private record GuildTarget(long guildId, ExemptionTargetType type, long targetId) {
    }

    private record GuildChannelKey(long guildId, long channelId) {
    }

    private final Set<GuildUser> admins = ConcurrentHashMap.newKeySet();
    private final Set<GuildUser> moderators = ConcurrentHashMap.newKeySet();
    private final Map<GuildTarget, TargetLookupResult> targets = new ConcurrentHashMap<>();
    private final Map<Long, String> channelNames = new ConcurrentHashMap<>();
    private final Set<GuildChannelKey> invalidTextChannels = ConcurrentHashMap.newKeySet();

    private final List<DeletedMessage> deletedMessages = new CopyOnWriteArrayList<>();
    private final List<ExecutedAction> executedActions = new CopyOnWriteArrayList<>();
    private final List<LiftedTimeout> liftedTimeouts = new CopyOnWriteArrayList<>();
    private final List<SentDirectMessage> directMessages = new CopyOnWriteArrayList<>();
    private final List<PostedLog> postedLogs = new CopyOnWriteArrayList<>();
    private final List<UpdatedLog> updatedLogs = new CopyOnWriteArrayList<>();

    private volatile RuntimeException nextAuthFailure;
    private volatile RuntimeException nextLookupFailure;
    private volatile boolean deleteMessageResult = true;
    private volatile boolean executeMemberActionResult = true;
    private volatile boolean sendDirectMessageResult = true;
    private volatile boolean liftTimeoutResult = true;
    private volatile boolean updateModerationLogResult = true;

    public void reset() {
        admins.clear();
        moderators.clear();
        targets.clear();
        channelNames.clear();
        invalidTextChannels.clear();
        deletedMessages.clear();
        executedActions.clear();
        liftedTimeouts.clear();
        directMessages.clear();
        postedLogs.clear();
        updatedLogs.clear();
        nextAuthFailure = null;
        nextLookupFailure = null;
        deleteMessageResult = true;
        executeMemberActionResult = true;
        sendDirectMessageResult = true;
        liftTimeoutResult = true;
        updateModerationLogResult = true;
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

    public void markInvalidTextChannel(long guildId, long channelId) {
        invalidTextChannels.add(new GuildChannelKey(guildId, channelId));
    }

    public void failNextAuthWith(RuntimeException exception) {
        this.nextAuthFailure = exception;
    }

    public void failNextLookupWith(RuntimeException exception) {
        this.nextLookupFailure = exception;
    }

    public void setDeleteMessageResult(boolean result) {
        this.deleteMessageResult = result;
    }

    public void setExecuteMemberActionResult(boolean result) {
        this.executeMemberActionResult = result;
    }

    public void setSendDirectMessageResult(boolean result) {
        this.sendDirectMessageResult = result;
    }

    public void setLiftTimeoutResult(boolean result) {
        this.liftTimeoutResult = result;
    }

    public void setUpdateModerationLogResult(boolean result) {
        this.updateModerationLogResult = result;
    }

    public List<DeletedMessage> deletedMessages() {
        return List.copyOf(deletedMessages);
    }

    public List<ExecutedAction> executedActions() {
        return List.copyOf(executedActions);
    }

    public List<LiftedTimeout> liftedTimeouts() {
        return List.copyOf(liftedTimeouts);
    }

    public List<SentDirectMessage> directMessages() {
        return List.copyOf(directMessages);
    }

    public List<PostedLog> postedLogs() {
        return List.copyOf(postedLogs);
    }

    public List<UpdatedLog> updatedLogs() {
        return List.copyOf(updatedLogs);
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
        RuntimeException failure = nextLookupFailure;
        if (failure != null) {
            nextLookupFailure = null;
            throw failure;
        }
        return ChannelLabelFormatter.formatChannelLabel(channelId, channelNames.get(channelId));
    }

    @Override
    public boolean isValidGuildTextChannel(long guildId, long channelId) {
        RuntimeException failure = nextLookupFailure;
        if (failure != null) {
            nextLookupFailure = null;
            throw failure;
        }
        return !invalidTextChannels.contains(new GuildChannelKey(guildId, channelId));
    }

    @Override
    public boolean deleteMessage(long guildId, long channelId, long messageId) {
        deletedMessages.add(new DeletedMessage(guildId, channelId, messageId));
        return deleteMessageResult;
    }

    @Override
    public boolean executeMemberAction(long guildId, long userId, EscalationStep step, String reason) {
        executedActions.add(new ExecutedAction(guildId, userId, step, reason));
        return executeMemberActionResult;
    }

    @Override
    public boolean liftTimeout(long guildId, long userId) {
        liftedTimeouts.add(new LiftedTimeout(guildId, userId));
        return liftTimeoutResult;
    }

    @Override
    public boolean sendDirectMessage(long userId, String message) {
        directMessages.add(new SentDirectMessage(userId, message));
        return sendDirectMessageResult;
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
        postedLogs.add(new PostedLog(
                guildId,
                moderationLogChannelId,
                record,
                includeApproveButton,
                includePardonButton,
                note
        ));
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
        updatedLogs.add(new UpdatedLog(
                guildId,
                moderationLogChannelId,
                moderationLogMessageId,
                record,
                offerSaveExceptionButton,
                note
        ));
        return updateModerationLogResult;
    }
}
