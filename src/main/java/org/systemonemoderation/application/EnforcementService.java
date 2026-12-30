package org.systemonemoderation.application;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import org.jboss.logging.Logger;
import org.systemonemoderation.domain.model.ActionType;
import org.systemonemoderation.domain.model.EscalationStep;
import org.systemonemoderation.domain.model.GuildConfig;
import org.systemonemoderation.domain.model.ModerationRule;
import org.systemonemoderation.domain.model.ViolationRecord;
import org.systemonemoderation.domain.model.ViolationStatus;
import org.systemonemoderation.domain.policy.EscalationSelector;
import org.systemonemoderation.domain.port.DiscordModerationPort;
import org.systemonemoderation.domain.port.EscalationStepRepository;
import org.systemonemoderation.domain.port.ModerationRuleRepository;
import org.systemonemoderation.domain.port.ViolationRecordRepository;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

/**
 * UC-006: Apply Enforcement Action (included by UC-002 and UC-005).
 */
@ApplicationScoped
public class EnforcementService {

    private static final Logger LOG = Logger.getLogger(EnforcementService.class);

    private final EscalationStepRepository escalationStepRepository;
    private final ViolationRecordRepository violationRecordRepository;
    private final ModerationRuleRepository moderationRuleRepository;
    private final DiscordModerationPort discordPort;

    @Inject
    public EnforcementService(
            EscalationStepRepository escalationStepRepository,
            ViolationRecordRepository violationRecordRepository,
            ModerationRuleRepository moderationRuleRepository,
            DiscordModerationPort discordPort
    ) {
        this.escalationStepRepository = escalationStepRepository;
        this.violationRecordRepository = violationRecordRepository;
        this.moderationRuleRepository = moderationRuleRepository;
        this.discordPort = discordPort;
    }

    // UC-006 BR-001: Count non-expired Enforced Violation Records within Guild retention period.
    // UC-006 BR-002: Select highest escalation step threshold <= active count (including current violation).
    // UC-006 BR-003: Execute Discord enforcement action deterministically per Escalation Step.
    // UC-006 BR-004: Send deterministic templated DM notification without generative AI.
    @Transactional
    public ViolationRecord applyEnforcement(GuildConfig config, ViolationRecord record, boolean updateExistingLog) {
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        int previousEnforced = violationRecordRepository.countActiveEnforced(
                record.guildId(),
                record.authorUserId(),
                now
        );
        int effectiveCount = previousEnforced + 1;

        List<EscalationStep> ladder = escalationStepRepository.findByGuildId(record.guildId());
        EscalationStep step = EscalationSelector.selectStep(record.guildId(), effectiveCount, ladder);

        ModerationRule triggeredRule = record.moderationRuleId() == null
                ? null
                : moderationRuleRepository.findByGuildAndId(record.guildId(), record.moderationRuleId()).orElse(null);

        ActionType finalAction = step.actionType();
        StringBuilder note = new StringBuilder();

        if (step.deleteMessage()) {
            boolean deleted = discordPort.deleteMessage(record.guildId(), record.channelId(), record.messageId());
            if (!deleted) {
                LOG.warnf("Discord message deletion failed for message %d in guild %d",
                        record.messageId(), record.guildId());
                note.append("Message already absent or missing delete permission. ");
                if (step.actionType() == ActionType.DELETE) {
                    finalAction = ActionType.MANUAL_REVIEW;
                }
            }
        }

        if (step.actionType() == ActionType.MANUAL_REVIEW) {
            note.append("Escalated for manual moderator review (active violations: ").append(effectiveCount).append(").");
        } else {
            String reason = "System One Moderation (" + record.violationCategory() + ")";
            boolean ok = discordPort.executeMemberAction(record.guildId(), record.authorUserId(), step, reason);
            if (!ok) {
                LOG.warnf("Discord enforcement action %s failed in guild %d; escalating to ManualReview",
                        step.actionType().dbValue(), record.guildId());
                finalAction = ActionType.MANUAL_REVIEW;
                note.append("Automatic enforcement could not be applied; escalated to ManualReview. ");
            } else if (step.notifyMember()) {
                String dmText = EscalationSelector.renderNotification(triggeredRule, record.violationCategory(), step);
                boolean dmDelivered = discordPort.sendDirectMessage(record.authorUserId(), dmText);
                if (!dmDelivered) {
                    note.append("Member has direct messages disabled; notice not delivered.");
                }
            }
        }

        ViolationRecord updated = violationRecordRepository.updateEnforcement(
                record.guildId(),
                record.id(),
                ViolationStatus.ENFORCED,
                finalAction,
                record.moderationLogMessageId()
        );

        // UC-002 BR-013: Handle unconfigured or unavailable Moderation Log gracefully.
        Long logChannelId = config.moderationLogChannelId();
        if (logChannelId == null) {
            LOG.warnf("Moderation Log channel is not configured for guild %d; ViolationRecord %d persisted without log post",
                    record.guildId(), record.id());
            return updated;
        }

        String finalNote = note.isEmpty() ? null : note.toString().trim();
        if (updateExistingLog && updated.moderationLogMessageId() != null) {
            boolean ok = discordPort.updateModerationLog(
                    record.guildId(),
                    logChannelId,
                    updated.moderationLogMessageId(),
                    updated,
                    false,
                    finalNote
            );
            if (!ok) {
                LOG.warnf("Failed to update Moderation Log message %d in guild %d",
                        updated.moderationLogMessageId(), record.guildId());
            }
            return updated;
        }

        Optional<Long> postedMessageId = discordPort.postModerationLog(
                record.guildId(),
                logChannelId,
                updated,
                false,
                true,
                finalNote
        );
        if (postedMessageId.isPresent()) {
            return violationRecordRepository.updateEnforcement(
                    record.guildId(),
                    record.id(),
                    ViolationStatus.ENFORCED,
                    finalAction,
                    postedMessageId.get()
            );
        }
        LOG.warnf("Failed to post Moderation Log entry in guild %d for ViolationRecord %d",
                record.guildId(), record.id());
        return updated;
    }
}
