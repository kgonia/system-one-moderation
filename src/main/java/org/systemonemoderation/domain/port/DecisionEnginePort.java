package org.systemonemoderation.domain.port;

import org.systemonemoderation.domain.model.BufferedMessage;
import org.systemonemoderation.domain.model.EvaluationResult.DecisionEvaluation;
import org.systemonemoderation.domain.model.GuildException;
import org.systemonemoderation.domain.model.IncomingMessage;
import org.systemonemoderation.domain.model.ModerationRule;

import java.util.List;

// NFR-009: Pluggable Decision Engine port isolated from moderation pipeline domain logic.
public interface DecisionEnginePort {
    DecisionEvaluation evaluate(
            IncomingMessage message,
            String channelLabel,
            int activeViolationCount,
            int linkCount,
            List<BufferedMessage> recentContext,
            List<ModerationRule> enabledRules,
            List<GuildException> guildExceptions
    );
}
