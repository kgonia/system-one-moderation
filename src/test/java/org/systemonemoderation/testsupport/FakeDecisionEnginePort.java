package org.systemonemoderation.testsupport;

import io.quarkus.test.Mock;
import jakarta.enterprise.context.ApplicationScoped;
import org.systemonemoderation.domain.model.BufferedMessage;
import org.systemonemoderation.domain.model.EvaluationResult.DecisionEvaluation;
import org.systemonemoderation.domain.model.GuildException;
import org.systemonemoderation.domain.model.IncomingMessage;
import org.systemonemoderation.domain.model.ModerationRule;
import org.systemonemoderation.domain.port.DecisionEnginePort;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;

/**
 * Reusable in-process fake for DecisionEnginePort so no test calls real TypeSafe/Jev APIs.
 */
@Mock
@ApplicationScoped
public class FakeDecisionEnginePort implements DecisionEnginePort {

    public record RecordedCall(
            long guildId,
            long messageId,
            String channelLabel,
            int activeViolationCount,
            int linkCount,
            List<BufferedMessage> recentContext,
            List<ModerationRule> enabledRules,
            List<GuildException> guildExceptions
    ) {
    }

    private final List<RecordedCall> calls = new CopyOnWriteArrayList<>();
    private volatile Supplier<DecisionEvaluation> behavior = FakeDecisionEnginePort::cleanEvaluation;

    public void reset() {
        calls.clear();
        behavior = FakeDecisionEnginePort::cleanEvaluation;
    }

    public void willReturn(DecisionEvaluation evaluation) {
        this.behavior = () -> evaluation;
    }

    public void willExecute(Supplier<DecisionEvaluation> supplier) {
        this.behavior = supplier;
    }

    public void willFailWith(RuntimeException exception) {
        this.behavior = () -> {
            throw exception;
        };
    }

    public List<RecordedCall> calls() {
        return List.copyOf(calls);
    }

    public static DecisionEvaluation cleanEvaluation() {
        return new DecisionEvaluation(
                "none",
                new BigDecimal("0.0500"),
                new BigDecimal("0.0500"),
                new BigDecimal("0.0100"),
                new BigDecimal("0.1000"),
                new BigDecimal("0.0100"),
                Map.of()
        );
    }

    @Override
    public DecisionEvaluation evaluate(
            IncomingMessage message,
            String channelLabel,
            int activeViolationCount,
            int linkCount,
            List<BufferedMessage> recentContext,
            List<ModerationRule> enabledRules,
            List<GuildException> guildExceptions
    ) {
        calls.add(new RecordedCall(
                message.guildId(),
                message.messageId(),
                channelLabel,
                activeViolationCount,
                linkCount,
                List.copyOf(recentContext),
                List.copyOf(enabledRules),
                List.copyOf(guildExceptions)
        ));
        return behavior.get();
    }
}
