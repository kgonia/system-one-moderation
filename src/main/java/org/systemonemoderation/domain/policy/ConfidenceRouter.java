package org.systemonemoderation.domain.policy;

import org.systemonemoderation.domain.model.ConfidenceZone;
import org.systemonemoderation.domain.model.DetectionSource;
import org.systemonemoderation.domain.model.EvaluationResult.CombinedVerdict;
import org.systemonemoderation.domain.model.EvaluationResult.DecisionEvaluation;
import org.systemonemoderation.domain.model.EvaluationResult.MediaEvaluation;
import org.systemonemoderation.domain.model.GuildConfig;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Map;

public final class ConfidenceRouter {

    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);

    private ConfidenceRouter() {
    }

    // UC-002 BR-011: Classify calibrated probability into High, Uncertain, or Low Confidence Zone.
    public static ConfidenceZone classifyZone(BigDecimal probability, GuildConfig config) {
        if (probability == null) {
            return ConfidenceZone.LOW;
        }
        if (probability.compareTo(config.highConfidenceThreshold()) >= 0) {
            return ConfidenceZone.HIGH;
        }
        if (probability.compareTo(config.uncertainConfidenceThreshold()) >= 0) {
            return ConfidenceZone.UNCERTAIN;
        }
        return ConfidenceZone.LOW;
    }

    // UC-002 BR-009: Escalate prompt-injection signal to at least Uncertain Confidence Zone.
    // UC-002 BR-010: Apply strictest-zone precedence across Decision Engine and Media Classifier.
    public static CombinedVerdict combine(
            DecisionEvaluation decision,
            MediaEvaluation media,
            GuildConfig config
    ) {
        Candidate bestText = bestTextCandidate(decision, config);
        Candidate bestMedia = bestMediaCandidate(media, config);

        boolean promptInjectionFlagged = decision != null
                && decision.promptInjectionProbability() != null
                && decision.promptInjectionProbability().compareTo(config.uncertainConfidenceThreshold()) >= 0;

        Candidate winner = pickWinner(bestText, bestMedia);

        ConfidenceZone zone = winner.zone();
        DetectionSource source = winner.source();
        String category = winner.category();
        BigDecimal score = winner.score();
        Long ruleId = winner.ruleId();

        if (promptInjectionFlagged && zone.severityRank() < ConfidenceZone.UNCERTAIN.severityRank()) {
            zone = ConfidenceZone.UNCERTAIN;
            source = DetectionSource.DECISION_ENGINE;
            category = "prompt_injection";
            score = clampScale(decision.promptInjectionProbability());
            ruleId = null;
        }

        return new CombinedVerdict(zone, source, category, score, ruleId, promptInjectionFlagged);
    }

    private static Candidate bestTextCandidate(DecisionEvaluation decision, GuildConfig config) {
        if (decision == null) {
            return Candidate.clean(DetectionSource.DECISION_ENGINE);
        }
        Candidate best = Candidate.clean(DetectionSource.DECISION_ENGINE);

        if (decision.phishingProbability() != null) {
            best = pickHigher(best, new Candidate(
                    classifyZone(decision.phishingProbability(), config),
                    DetectionSource.DECISION_ENGINE,
                    "spam_scam",
                    clampScale(decision.phishingProbability()),
                    null
            ));
        }

        if (decision.violationCategory() != null
                && !"none".equalsIgnoreCase(decision.violationCategory())
                && decision.violationProbability() != null) {
            best = pickHigher(best, new Candidate(
                    classifyZone(decision.violationProbability(), config),
                    DetectionSource.DECISION_ENGINE,
                    decision.violationCategory(),
                    clampScale(decision.violationProbability()),
                    null
            ));
        }

        if (decision.customRuleProbabilities() != null) {
            for (Map.Entry<Long, BigDecimal> entry : decision.customRuleProbabilities().entrySet()) {
                BigDecimal prob = entry.getValue();
                if (prob == null) {
                    continue;
                }
                best = pickHigher(best, new Candidate(
                        classifyZone(prob, config),
                        DetectionSource.DECISION_ENGINE,
                        "custom_rule",
                        clampScale(prob),
                        entry.getKey()
                ));
            }
        }
        return best;
    }

    private static Candidate bestMediaCandidate(MediaEvaluation media, GuildConfig config) {
        if (media == null || media.maxScore() == null) {
            return Candidate.clean(DetectionSource.MEDIA_CLASSIFIER);
        }
        String category = (media.flaggedCategory() == null || media.flaggedCategory().isBlank())
                ? "media_policy_violation"
                : media.flaggedCategory();
        return new Candidate(
                classifyZone(media.maxScore(), config),
                DetectionSource.MEDIA_CLASSIFIER,
                category,
                clampScale(media.maxScore()),
                null
        );
    }

    private static Candidate pickWinner(Candidate text, Candidate media) {
        if (media.zone().severityRank() > text.zone().severityRank()) {
            return media;
        }
        if (text.zone().severityRank() > media.zone().severityRank()) {
            return text;
        }
        if (media.score().compareTo(text.score()) > 0) {
            return media;
        }
        // Tie favors Decision Engine per UC-002 BR-010.
        return text;
    }

    private static Candidate pickHigher(Candidate current, Candidate candidate) {
        if (candidate.zone().severityRank() > current.zone().severityRank()) {
            return candidate;
        }
        if (candidate.zone().severityRank() == current.zone().severityRank()
                && candidate.score().compareTo(current.score()) > 0) {
            return candidate;
        }
        return current;
    }

    private static BigDecimal clampScale(BigDecimal value) {
        if (value == null) {
            return ZERO;
        }
        BigDecimal clamped = value.max(BigDecimal.ZERO).min(BigDecimal.ONE);
        return clamped.setScale(4, RoundingMode.HALF_UP);
    }

    private record Candidate(
            ConfidenceZone zone,
            DetectionSource source,
            String category,
            BigDecimal score,
            Long ruleId
    ) {
        static Candidate clean(DetectionSource source) {
            return new Candidate(ConfidenceZone.LOW, source, "none", ZERO, null);
        }
    }
}
