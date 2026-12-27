package org.systemonemoderation.application;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.jboss.logging.Logger;
import org.systemonemoderation.adapter.cache.InMemoryFloodTracker;
import org.systemonemoderation.domain.model.BufferedMessage;
import org.systemonemoderation.domain.model.ConfidenceZone;
import org.systemonemoderation.domain.model.DetectionSource;
import org.systemonemoderation.domain.model.EvaluationResult.CombinedVerdict;
import org.systemonemoderation.domain.model.EvaluationResult.DecisionEvaluation;
import org.systemonemoderation.domain.model.EvaluationResult.MediaEvaluation;
import org.systemonemoderation.domain.model.Exemption;
import org.systemonemoderation.domain.model.GuildConfig;
import org.systemonemoderation.domain.model.GuildException;
import org.systemonemoderation.domain.model.IncomingMessage;
import org.systemonemoderation.domain.model.ModerationRule;
import org.systemonemoderation.domain.model.ViolationRecord;
import org.systemonemoderation.domain.model.ViolationStatus;
import org.systemonemoderation.domain.policy.ChannelLabelFormatter;
import org.systemonemoderation.domain.policy.ConfidenceRouter;
import org.systemonemoderation.domain.policy.LocalFilterEvaluator;
import org.systemonemoderation.domain.policy.LocalFilterEvaluator.LocalViolation;
import org.systemonemoderation.domain.port.BlockedDomainRepository;
import org.systemonemoderation.domain.port.ContextBufferPort;
import org.systemonemoderation.domain.port.DecisionEnginePort;
import org.systemonemoderation.domain.port.DiscordModerationPort;
import org.systemonemoderation.domain.port.ExemptionRepository;
import org.systemonemoderation.domain.port.GuildExceptionRepository;
import org.systemonemoderation.domain.port.MediaClassifierPort;
import org.systemonemoderation.domain.port.ModerationRuleRepository;
import org.systemonemoderation.domain.port.ViolationRecordRepository;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * UC-002: Moderate Guild Message (4-layer hybrid moderation pipeline with fail-open degradation).
 */
@ApplicationScoped
public class MessageModerationService {

    private static final Logger LOG = Logger.getLogger(MessageModerationService.class);
    private static final int MAX_VIOLATION_EXCERPT_CHARS = 500;

    private final GuildConfigurationService guildConfigurationService;
    private final ExemptionRepository exemptionRepository;
    private final BlockedDomainRepository blockedDomainRepository;
    private final ModerationRuleRepository moderationRuleRepository;
    private final GuildExceptionRepository guildExceptionRepository;
    private final ViolationRecordRepository violationRecordRepository;
    private final ContextBufferPort contextBuffer;
    private final InMemoryFloodTracker floodTracker;
    private final GuildConcurrencyLimiter concurrencyLimiter;
    private final DecisionEnginePort decisionEngine;
    private final MediaClassifierPort mediaClassifier;
    private final EnforcementService enforcementService;
    private final DiscordModerationPort discordPort;

    @Inject
    public MessageModerationService(
            GuildConfigurationService guildConfigurationService,
            ExemptionRepository exemptionRepository,
            BlockedDomainRepository blockedDomainRepository,
            ModerationRuleRepository moderationRuleRepository,
            GuildExceptionRepository guildExceptionRepository,
            ViolationRecordRepository violationRecordRepository,
            ContextBufferPort contextBuffer,
            InMemoryFloodTracker floodTracker,
            GuildConcurrencyLimiter concurrencyLimiter,
            DecisionEnginePort decisionEngine,
            MediaClassifierPort mediaClassifier,
            EnforcementService enforcementService,
            DiscordModerationPort discordPort
    ) {
        this.guildConfigurationService = guildConfigurationService;
        this.exemptionRepository = exemptionRepository;
        this.blockedDomainRepository = blockedDomainRepository;
        this.moderationRuleRepository = moderationRuleRepository;
        this.guildExceptionRepository = guildExceptionRepository;
        this.violationRecordRepository = violationRecordRepository;
        this.contextBuffer = contextBuffer;
        this.floodTracker = floodTracker;
        this.concurrencyLimiter = concurrencyLimiter;
        this.decisionEngine = decisionEngine;
        this.mediaClassifier = mediaClassifier;
        this.enforcementService = enforcementService;
        this.discordPort = discordPort;
    }

    public void moderate(IncomingMessage message) {
        // UC-002 BR-001: Always ignore moderation bot's own messages before any DB lookup.
        if (message.authorIsSelfBot()) {
            return;
        }

        // UC-002 BR-002: Scope all configuration, exemptions, rules, and records to guild_id.
        GuildConfig config = guildConfigurationService.getOrInitialize(message.guildId());
        List<Exemption> exemptions = exemptionRepository.findByGuildId(message.guildId());
        if (LocalFilterEvaluator.isExempt(message, exemptions)) {
            return;
        }

        // Layer 0 — Deterministic Local Filter (UC-002 BR-003)
        int recentAuthorCount = message.edited()
                ? 0
                : floodTracker.recordAndCount(
                        message.guildId(),
                        message.authorUserId(),
                        message.occurredAt(),
                        config.floodWindowSeconds()
                );
        Set<String> blockedDomains = blockedDomainRepository.findEffectiveDomains(
                message.guildId(),
                config.useGlobalBlocklist()
        );
        Optional<LocalViolation> localViolation = LocalFilterEvaluator.evaluate(
                message,
                config,
                recentAuthorCount,
                blockedDomains
        );
        if (localViolation.isPresent()) {
            handleLocalFilterViolation(config, message, localViolation.get());
            return;
        }

        boolean hasText = message.content() != null && !message.content().isBlank();
        boolean hasMedia = mediaClassifier.isEnabled()
                && message.mediaAttachments() != null
                && !message.mediaAttachments().isEmpty();

        // UC-002 A4: Skip AI when neither text nor configured Media Classifier attachments exist.
        if (!hasText && !hasMedia) {
            return;
        }

        // UC-002 BR-006: Enforce per-Guild AI concurrency limit; fail open when saturated.
        if (!concurrencyLimiter.tryAcquireGuildPermit(message.guildId(), config.maxConcurrentAiRequests())) {
            LOG.warnf("Per-Guild AI concurrency ceiling (%d) reached for guild %d; failing open",
                    config.maxConcurrentAiRequests(), message.guildId());
            updateContextBufferIfText(message);
            return;
        }

        try {
            evaluateWithAi(config, message, hasText, hasMedia);
        } finally {
            concurrencyLimiter.releaseGuildPermit(message.guildId());
        }
    }

    private void handleLocalFilterViolation(GuildConfig config, IncomingMessage message, LocalViolation violation) {
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        OffsetDateTime expiresAt = now.plusDays(config.retentionDays());
        ViolationStatus initialStatus = config.shadowModeEnabled()
                ? ViolationStatus.SHADOW_LOGGED
                : ViolationStatus.PENDING_REVIEW;

        // UC-002 BR-012: Persist Violation Record with truncated excerpt and retention expiry.
        ViolationRecord saved = violationRecordRepository.insert(new ViolationRecord(
                null,
                message.guildId(),
                null,
                message.channelId(),
                message.messageId(),
                message.authorUserId(),
                truncateExcerpt(message),
                DetectionSource.LOCAL_FILTER,
                violation.category(),
                null,
                ConfidenceZone.DETERMINISTIC,
                initialStatus,
                null,
                null,
                null,
                null,
                now,
                expiresAt
        ));

        if (config.shadowModeEnabled()) {
            postLogOrWarn(config, saved, false, false, "Shadow Mode (Local Filter): " + violation.reason());
            updateContextBufferIfText(message);
            return;
        }
        enforcementService.applyEnforcement(config, saved, false);
    }

    private void evaluateWithAi(GuildConfig config, IncomingMessage message, boolean hasText, boolean hasMedia) {
        // UC-002 BR-004 / BR-005: Gather bounded volatile Context Buffer and safe private-channel label.
        List<BufferedMessage> recentContext = contextBuffer.getRecentMessages(message.guildId(), message.channelId());
        String channelLabel = ChannelLabelFormatter.formatChannelLabel(message.channelId(), message.rawChannelName());
        List<ModerationRule> enabledRules = hasText
                ? moderationRuleRepository.findEnabledByGuildId(message.guildId())
                : List.of();
        List<GuildException> guildExceptions = hasText
                ? guildExceptionRepository.findByGuildId(message.guildId())
                : List.of();
        int activeViolations = hasText
                ? violationRecordRepository.countActiveEnforced(
                        message.guildId(),
                        message.authorUserId(),
                        OffsetDateTime.now(ZoneOffset.UTC)
                )
                : 0;
        int linkCount = hasText ? LocalFilterEvaluator.countLinks(message.content()) : 0;

        // UC-002 BR-007 / BR-008: Execute text Decision Engine and optional Media Classifier in parallel.
        CompletableFuture<DecisionEvaluation> textFuture = hasText
                ? CompletableFuture.supplyAsync(() -> decisionEngine.evaluate(
                        message, channelLabel, activeViolations, linkCount, recentContext, enabledRules, guildExceptions))
                : CompletableFuture.completedFuture(null);

        CompletableFuture<MediaEvaluation> mediaFuture = hasMedia
                ? CompletableFuture.supplyAsync(() -> mediaClassifier.classify(message.mediaAttachments()))
                : CompletableFuture.completedFuture(null);

        DecisionEvaluation textResult = null;
        boolean textFailed = false;
        if (hasText) {
            try {
                textResult = textFuture.join();
            } catch (Exception e) {
                textFailed = true;
                LOG.warnf("Decision Engine failed for guild %d (%s); applying fail-open rules",
                        message.guildId(), e.getClass().getSimpleName());
            }
        }

        MediaEvaluation mediaResult = null;
        boolean mediaFailed = false;
        if (hasMedia) {
            try {
                mediaResult = mediaFuture.join();
            } catch (Exception e) {
                mediaFailed = true;
                LOG.warnf("Media Classifier failed for guild %d (%s); applying fail-open rules",
                        message.guildId(), e.getClass().getSimpleName());
            }
        }

        // UC-002 BR-014: Total AI failure fails open without persisting any Violation Record.
        boolean anySucceeded = (hasText && !textFailed && textResult != null)
                || (hasMedia && !mediaFailed && mediaResult != null);
        if (!anySucceeded) {
            updateContextBufferIfText(message);
            return;
        }

        CombinedVerdict verdict = ConfidenceRouter.combine(textResult, mediaResult, config);
        if (verdict.confidenceZone() == ConfidenceZone.LOW) {
            // UC-002 BR-004: Clean messages remain strictly in RAM Context Buffer.
            updateContextBufferIfText(message);
            return;
        }

        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        OffsetDateTime expiresAt = now.plusDays(config.retentionDays());

        if (config.shadowModeEnabled()) {
            ViolationRecord saved = violationRecordRepository.insert(new ViolationRecord(
                    null,
                    message.guildId(),
                    verdict.triggeredModerationRuleId(),
                    message.channelId(),
                    message.messageId(),
                    message.authorUserId(),
                    truncateExcerpt(message),
                    verdict.detectionSource(),
                    verdict.violationCategory(),
                    verdict.confidenceScore(),
                    verdict.confidenceZone(),
                    ViolationStatus.SHADOW_LOGGED,
                    null,
                    null,
                    null,
                    null,
                    now,
                    expiresAt
            ));
            String note = verdict.promptInjectionFlagged()
                    ? "Shadow Mode (Prompt Injection signal detected)"
                    : "Shadow Mode proposal";
            postLogOrWarn(config, saved, false, false, note);
            updateContextBufferIfText(message);
            return;
        }

        if (verdict.confidenceZone() == ConfidenceZone.UNCERTAIN) {
            ViolationRecord saved = violationRecordRepository.insert(new ViolationRecord(
                    null,
                    message.guildId(),
                    verdict.triggeredModerationRuleId(),
                    message.channelId(),
                    message.messageId(),
                    message.authorUserId(),
                    truncateExcerpt(message),
                    verdict.detectionSource(),
                    verdict.violationCategory(),
                    verdict.confidenceScore(),
                    ConfidenceZone.UNCERTAIN,
                    ViolationStatus.PENDING_REVIEW,
                    null,
                    null,
                    null,
                    null,
                    now,
                    expiresAt
            ));
            String note = verdict.promptInjectionFlagged()
                    ? "Prompt-injection signal escalated for human review"
                    : "Uncertain Confidence Zone — awaiting moderator review";
            postLogOrWarn(config, saved, true, true, note);
            updateContextBufferIfText(message);
            return;
        }

        // High Confidence Zone outside Shadow Mode -> persist & enforce via UC-006
        ViolationRecord saved = violationRecordRepository.insert(new ViolationRecord(
                null,
                message.guildId(),
                verdict.triggeredModerationRuleId(),
                message.channelId(),
                message.messageId(),
                message.authorUserId(),
                truncateExcerpt(message),
                verdict.detectionSource(),
                verdict.violationCategory(),
                verdict.confidenceScore(),
                ConfidenceZone.HIGH,
                ViolationStatus.PENDING_REVIEW,
                null,
                null,
                null,
                null,
                now,
                expiresAt
        ));
        enforcementService.applyEnforcement(config, saved, false);
    }

    // UC-002 BR-013: Persist Violation Record even when Moderation Log channel is unconfigured or unavailable.
    private void postLogOrWarn(
            GuildConfig config,
            ViolationRecord record,
            boolean includeApproveButton,
            boolean includePardonButton,
            String note
    ) {
        if (config.moderationLogChannelId() == null) {
            LOG.warnf("Moderation Log channel is not configured for guild %d; ViolationRecord %d stored without log post",
                    record.guildId(), record.id());
            return;
        }
        Optional<Long> logMsgId = discordPort.postModerationLog(
                record.guildId(),
                config.moderationLogChannelId(),
                record,
                includeApproveButton,
                includePardonButton,
                note
        );
        if (logMsgId.isPresent()) {
            violationRecordRepository.updateEnforcement(
                    record.guildId(),
                    record.id(),
                    record.status(),
                    record.appliedAction(),
                    logMsgId.get()
            );
        } else {
            LOG.warnf("Failed to post Moderation Log entry in guild %d for ViolationRecord %d",
                    record.guildId(), record.id());
        }
    }

    private void updateContextBufferIfText(IncomingMessage message) {
        if (message.content() == null || message.content().isBlank()) {
            return;
        }
        BufferedMessage entry = new BufferedMessage(
                message.messageId(),
                message.authorUserId(),
                message.authorLabel(),
                message.content(),
                message.replyToMessageId(),
                message.occurredAt()
        );
        if (message.edited()) {
            contextBuffer.updateMessage(message.guildId(), message.channelId(), entry);
        } else {
            contextBuffer.recordMessage(message.guildId(), message.channelId(), entry);
        }
    }

    private static String truncateExcerpt(IncomingMessage message) {
        String raw = message.content();
        if (raw == null || raw.isBlank()) {
            raw = "[media attachment]";
        }
        if (raw.length() > MAX_VIOLATION_EXCERPT_CHARS) {
            return raw.substring(0, MAX_VIOLATION_EXCERPT_CHARS);
        }
        return raw;
    }
}
