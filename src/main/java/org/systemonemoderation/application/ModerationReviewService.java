package org.systemonemoderation.application;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import org.jboss.logging.Logger;
import org.systemonemoderation.domain.model.ActionType;
import org.systemonemoderation.domain.model.GuildConfig;
import org.systemonemoderation.domain.model.ViolationRecord;
import org.systemonemoderation.domain.model.ViolationStatus;
import org.systemonemoderation.domain.port.DiscordModerationPort;
import org.systemonemoderation.domain.port.ViolationRecordRepository;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;

/**
 * UC-005: Review Moderation Flag (Approve pending flag via UC-006, or Pardon pending/enforced record).
 */
@ApplicationScoped
public class ModerationReviewService {

    private static final Logger LOG = Logger.getLogger(ModerationReviewService.class);

    private final GuildConfigurationService guildConfigurationService;
    private final ViolationRecordRepository violationRecordRepository;
    private final EnforcementService enforcementService;
    private final DiscordModerationPort discordPort;

    @Inject
    public ModerationReviewService(
            GuildConfigurationService guildConfigurationService,
            ViolationRecordRepository violationRecordRepository,
            EnforcementService enforcementService,
            DiscordModerationPort discordPort
    ) {
        this.guildConfigurationService = guildConfigurationService;
        this.violationRecordRepository = violationRecordRepository;
        this.enforcementService = enforcementService;
        this.discordPort = discordPort;
    }

    // UC-005 BR-001: Verify Guild Moderator privileges before approving a flag.
    // UC-005 BR-002: Resolve Violation Record strictly within the Guild.
    // UC-005 BR-003: Approve is allowed only for PendingReview records.
    // UC-005 BR-004: Record reviewer id and review timestamp together.
    @Transactional
    public ViolationRecord approveFlag(long guildId, long moderatorUserId, long violationRecordId) {
        requireGuildModerator(guildId, moderatorUserId);
        GuildConfig config = guildConfigurationService.getOrInitialize(guildId);

        ViolationRecord existing = violationRecordRepository.findByGuildAndId(guildId, violationRecordId)
                .orElseThrow(() -> new IllegalStateException("Violation Record no longer exists or has expired"));

        if (existing.status() != ViolationStatus.PENDING_REVIEW) {
            refreshModerationLogDisplay(config, existing);
            throw new IllegalStateException("Violation Record in status " + existing.status().dbValue() + " cannot be approved");
        }

        OffsetDateTime reviewedAt = OffsetDateTime.now(ZoneOffset.UTC);
        ViolationRecord reviewed = violationRecordRepository.updateReview(
                guildId,
                violationRecordId,
                ViolationStatus.PENDING_REVIEW,
                moderatorUserId,
                reviewedAt
        );
        return enforcementService.applyEnforcement(config, reviewed, true);
    }

    // UC-005 BR-003: Pardon is allowed for PendingReview or Enforced records only.
    // UC-005 BR-004: Record reviewer id and review timestamp together.
    @Transactional
    public ViolationRecord pardonViolation(long guildId, long moderatorUserId, long violationRecordId) {
        requireGuildModerator(guildId, moderatorUserId);
        GuildConfig config = guildConfigurationService.getOrInitialize(guildId);

        ViolationRecord existing = violationRecordRepository.findByGuildAndId(guildId, violationRecordId)
                .orElseThrow(() -> new IllegalStateException("Violation Record no longer exists or has expired"));

        if (existing.status() != ViolationStatus.PENDING_REVIEW && existing.status() != ViolationStatus.ENFORCED) {
            refreshModerationLogDisplay(config, existing);
            throw new IllegalStateException("Violation Record in status " + existing.status().dbValue() + " cannot be pardoned");
        }

        OffsetDateTime reviewedAt = OffsetDateTime.now(ZoneOffset.UTC);
        ViolationRecord pardoned = violationRecordRepository.updateReview(
                guildId,
                violationRecordId,
                ViolationStatus.PARDONED,
                moderatorUserId,
                reviewedAt
        );

        if (existing.appliedAction() == ActionType.TIMEOUT) {
            discordPort.liftTimeout(guildId, existing.authorUserId());
        }

        if (config.moderationLogChannelId() != null && pardoned.moderationLogMessageId() != null) {
            boolean updated = discordPort.updateModerationLog(
                    guildId,
                    config.moderationLogChannelId(),
                    pardoned.moderationLogMessageId(),
                    pardoned,
                    true,
                    "Pardoned by moderator <@" + moderatorUserId + ">"
            );
            if (!updated) {
                LOG.warnf("Failed to update Moderation Log message %d after pardon in guild %d",
                        pardoned.moderationLogMessageId(), guildId);
            }
        }
        return pardoned;
    }

    private void refreshModerationLogDisplay(GuildConfig config, ViolationRecord existing) {
        if (config.moderationLogChannelId() == null || existing.moderationLogMessageId() == null) {
            return;
        }
        boolean offerSaveException = existing.status() == ViolationStatus.PARDONED;
        boolean updated = discordPort.updateModerationLog(
                existing.guildId(),
                config.moderationLogChannelId(),
                existing.moderationLogMessageId(),
                existing,
                offerSaveException,
                "Status refreshed: " + existing.status().dbValue()
        );
        if (!updated) {
            LOG.warnf("Failed to refresh Moderation Log message %d in guild %d",
                    existing.moderationLogMessageId(), existing.guildId());
        }
    }

    private void requireGuildModerator(long guildId, long userId) {
        if (!discordPort.hasGuildModeratorPrivilege(guildId, userId)) {
            throw new SecurityException("You need Moderate Members, Manage Server, or Administrator permission in this Guild");
        }
    }
}
