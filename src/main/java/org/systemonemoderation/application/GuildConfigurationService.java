package org.systemonemoderation.application;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import org.systemonemoderation.domain.model.ActionType;
import org.systemonemoderation.domain.model.BlockedDomain;
import org.systemonemoderation.domain.model.EscalationStep;
import org.systemonemoderation.domain.model.GuildConfig;
import org.systemonemoderation.domain.policy.EscalationSelector;
import org.systemonemoderation.domain.policy.LocalFilterEvaluator;
import org.systemonemoderation.domain.port.BlockedDomainRepository;
import org.systemonemoderation.domain.port.DiscordModerationPort;
import org.systemonemoderation.domain.port.EscalationStepRepository;
import org.systemonemoderation.domain.port.GuildRepository;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

/**
 * UC-004: Configure Guild Moderation (lazy bootstrap, settings, Shadow Mode, escalation ladder, blocked domains).
 */
@ApplicationScoped
public class GuildConfigurationService {

    public record GuildConfigSummary(
            GuildConfig config,
            String moderationLogChannelLabel,
            List<EscalationStep> escalationSteps,
            List<BlockedDomain> blockedDomains
    ) {
    }

    private final InstanceConfig instanceConfig;
    private final GuildRepository guildRepository;
    private final EscalationStepRepository escalationStepRepository;
    private final BlockedDomainRepository blockedDomainRepository;
    private final DiscordModerationPort discordPort;

    @Inject
    public GuildConfigurationService(
            InstanceConfig instanceConfig,
            GuildRepository guildRepository,
            EscalationStepRepository escalationStepRepository,
            BlockedDomainRepository blockedDomainRepository,
            DiscordModerationPort discordPort
    ) {
        this.instanceConfig = instanceConfig;
        this.guildRepository = guildRepository;
        this.escalationStepRepository = escalationStepRepository;
        this.blockedDomainRepository = blockedDomainRepository;
        this.discordPort = discordPort;
    }

    // UC-004 BR-001: Initialize missing Guild configuration and default 4-step escalation ladder lazily.
    @Transactional
    public GuildConfig getOrInitialize(long guildId) {
        GuildConfig existing = guildRepository.findByGuildId(guildId).orElse(null);
        if (existing != null) {
            return existing;
        }
        InstanceConfig.BootstrapConfig b = instanceConfig.bootstrap();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        GuildConfig initial = new GuildConfig(
                guildId,
                null,
                b.shadowModeEnabled(),
                b.useGlobalBlocklist(),
                b.highConfidenceThreshold(),
                b.uncertainConfidenceThreshold(),
                b.maxConcurrentAiRequests(),
                b.floodMaxMessages(),
                b.floodWindowSeconds(),
                b.maxMentionsPerMessage(),
                b.retentionDays(),
                now,
                now
        );
        GuildConfig saved = guildRepository.upsert(initial);
        escalationStepRepository.insertDefaultsIfEmpty(guildId, EscalationSelector.defaultLadder(guildId));
        return saved;
    }

    public GuildConfigSummary viewConfiguration(long guildId, long actorUserId) {
        requireGuildAdmin(guildId, actorUserId);
        GuildConfig cfg = getOrInitialize(guildId);
        // UC-001 BR-006: Resolve Moderation Log channel display label defensively for private channels.
        String logLabel = cfg.moderationLogChannelId() == null
                ? "(not configured)"
                : discordPort.resolveChannelLabel(guildId, cfg.moderationLogChannelId());
        return new GuildConfigSummary(
                cfg,
                logLabel,
                escalationStepRepository.findByGuildId(guildId),
                blockedDomainRepository.findByGuildId(guildId)
        );
    }

    // UC-004 BR-004: Toggle Shadow Mode immediately for subsequent evaluations.
    @Transactional
    public GuildConfig setShadowMode(long guildId, long actorUserId, boolean enabled) {
        requireGuildAdmin(guildId, actorUserId);
        GuildConfig current = getOrInitialize(guildId);
        return guildRepository.upsert(new GuildConfig(
                current.guildId(),
                current.moderationLogChannelId(),
                enabled,
                current.useGlobalBlocklist(),
                current.highConfidenceThreshold(),
                current.uncertainConfidenceThreshold(),
                current.maxConcurrentAiRequests(),
                current.floodMaxMessages(),
                current.floodWindowSeconds(),
                current.maxMentionsPerMessage(),
                current.retentionDays(),
                current.createdAt(),
                OffsetDateTime.now(ZoneOffset.UTC)
        ));
    }

    // UC-004 BR-002: Update Guild settings while enforcing threshold and numeric bounds.
    @Transactional
    public GuildConfig updateSettings(
            long guildId,
            long actorUserId,
            Long moderationLogChannelId,
            Boolean useGlobalBlocklist,
            BigDecimal highConfidenceThreshold,
            BigDecimal uncertainConfidenceThreshold,
            Integer maxConcurrentAiRequests,
            Integer floodMaxMessages,
            Integer floodWindowSeconds,
            Integer maxMentionsPerMessage,
            Integer retentionDays
    ) {
        requireGuildAdmin(guildId, actorUserId);
        GuildConfig current = getOrInitialize(guildId);

        if (moderationLogChannelId != null && !discordPort.isValidGuildTextChannel(guildId, moderationLogChannelId)) {
            throw new IllegalArgumentException("Specified Moderation Log channel is not a valid text channel in this Guild");
        }

        GuildConfig updated = new GuildConfig(
                current.guildId(),
                moderationLogChannelId != null ? moderationLogChannelId : current.moderationLogChannelId(),
                current.shadowModeEnabled(),
                useGlobalBlocklist != null ? useGlobalBlocklist : current.useGlobalBlocklist(),
                highConfidenceThreshold != null ? highConfidenceThreshold : current.highConfidenceThreshold(),
                uncertainConfidenceThreshold != null ? uncertainConfidenceThreshold : current.uncertainConfidenceThreshold(),
                maxConcurrentAiRequests != null ? maxConcurrentAiRequests : current.maxConcurrentAiRequests(),
                floodMaxMessages != null ? floodMaxMessages : current.floodMaxMessages(),
                floodWindowSeconds != null ? floodWindowSeconds : current.floodWindowSeconds(),
                maxMentionsPerMessage != null ? maxMentionsPerMessage : current.maxMentionsPerMessage(),
                retentionDays != null ? retentionDays : current.retentionDays(),
                current.createdAt(),
                OffsetDateTime.now(ZoneOffset.UTC)
        );
        updated.validate();
        return guildRepository.upsert(updated);
    }

    // UC-004 BR-003: Upsert validated escalation ladder step scoped to the Guild.
    @Transactional
    public EscalationStep configureEscalationStep(
            long guildId,
            long actorUserId,
            int threshold,
            ActionType actionType,
            boolean deleteMessage,
            Integer timeoutMinutes,
            boolean notifyMember
    ) {
        requireGuildAdmin(guildId, actorUserId);
        getOrInitialize(guildId);
        EscalationStep step = new EscalationStep(
                null,
                guildId,
                threshold,
                actionType,
                deleteMessage,
                timeoutMinutes,
                notifyMember
        );
        step.validate();
        return escalationStepRepository.upsert(step);
    }

    // UC-004 BR-005: Normalize and persist unique Guild blocked domain.
    @Transactional
    public BlockedDomain addBlockedDomain(long guildId, long actorUserId, String rawDomain, String reason) {
        requireGuildAdmin(guildId, actorUserId);
        getOrInitialize(guildId);
        String normalized = LocalFilterEvaluator.normalizeDomain(rawDomain);
        if (blockedDomainRepository.existsByGuildAndDomain(guildId, normalized)) {
            throw new IllegalStateException("Domain is already in the Guild blocklist: " + normalized);
        }
        String sanitizedReason = (reason != null && reason.length() > 255) ? reason.substring(0, 255) : reason;
        return blockedDomainRepository.insertGuildDomain(new BlockedDomain(
                null,
                guildId,
                normalized,
                sanitizedReason,
                actorUserId,
                OffsetDateTime.now(ZoneOffset.UTC)
        ));
    }

    @Transactional
    public void removeBlockedDomain(long guildId, long actorUserId, String rawDomain) {
        requireGuildAdmin(guildId, actorUserId);
        getOrInitialize(guildId);
        String normalized = LocalFilterEvaluator.normalizeDomain(rawDomain);
        if (!blockedDomainRepository.deleteGuildDomain(guildId, normalized)) {
            throw new IllegalStateException("Domain was not found in the Guild blocklist: " + normalized);
        }
    }

    // UC-001 BR-001: Verify Guild Administrator privileges (Manage Server or Administrator).
    private void requireGuildAdmin(long guildId, long userId) {
        if (!discordPort.hasGuildAdminPrivilege(guildId, userId)) {
            throw new SecurityException("You need Manage Server or Administrator permission in this Guild");
        }
    }
}
