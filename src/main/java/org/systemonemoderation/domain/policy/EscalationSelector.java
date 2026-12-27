package org.systemonemoderation.domain.policy;

import org.systemonemoderation.domain.model.ActionType;
import org.systemonemoderation.domain.model.EscalationStep;
import org.systemonemoderation.domain.model.ModerationRule;

import java.util.Comparator;
import java.util.List;

public final class EscalationSelector {

    private EscalationSelector() {
    }

    // UC-006 BR-002: Select highest escalation threshold <= active violation count; fallback to Warn + Delete.
    public static EscalationStep selectStep(long guildId, int activeViolationCount, List<EscalationStep> steps) {
        if (steps == null || steps.isEmpty()) {
            return fallbackStep(guildId);
        }
        return steps.stream()
                .filter(step -> step.violationCountThreshold() <= activeViolationCount)
                .max(Comparator.comparingInt(EscalationStep::violationCountThreshold))
                .orElseGet(() -> fallbackStep(guildId));
    }

    // UC-006 BR-004: Render deterministic templated DM notification without generative AI.
    public static String renderNotification(
            ModerationRule triggeredRule,
            String violationCategory,
            EscalationStep step
    ) {
        if (triggeredRule != null
                && triggeredRule.notificationTemplate() != null
                && !triggeredRule.notificationTemplate().isBlank()) {
            return triggeredRule.notificationTemplate();
        }
        String reason = switch (violationCategory == null ? "" : violationCategory.toLowerCase()) {
            case "spam_scam", "blocked_domain", "flood_spam" ->
                    "Your message violated the community's anti-spam and anti-phishing policy.";
            case "excessive_mentions" ->
                    "Your message exceeded the allowed number of mentions in a single message.";
            case "harassment" ->
                    "Your message violated the community's respectful-communication policy.";
            case "nsfw", "media_policy_violation" ->
                    "Your message or attachment violated the community's media safety policy.";
            default ->
                    "Your message violated the community's moderation rules (" + violationCategory + ").";
        };
        String actionSuffix = switch (step.actionType()) {
            case WARN -> " Action taken: Warning.";
            case DELETE -> " Action taken: Message deleted.";
            case TIMEOUT -> " Action taken: Timeout for " + step.timeoutDurationMinutes() + " minute(s).";
            case KICK -> " Action taken: Removed from the server.";
            case BAN -> " Action taken: Banned from the server.";
            case MANUAL_REVIEW -> " Your case has been escalated for moderator review.";
        };
        return reason + actionSuffix;
    }

    // UC-004 BR-001: Default 4-step escalation ladder for lazily bootstrapped Guilds.
    public static List<EscalationStep> defaultLadder(long guildId) {
        return List.of(
                new EscalationStep(null, guildId, 1, ActionType.WARN, true, null, true),
                new EscalationStep(null, guildId, 2, ActionType.TIMEOUT, true, 10, true),
                new EscalationStep(null, guildId, 3, ActionType.TIMEOUT, true, 60, true),
                new EscalationStep(null, guildId, 4, ActionType.MANUAL_REVIEW, true, null, false)
        );
    }

    private static EscalationStep fallbackStep(long guildId) {
        return new EscalationStep(null, guildId, 1, ActionType.WARN, true, null, true);
    }
}
