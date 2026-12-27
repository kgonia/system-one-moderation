package org.systemonemoderation.domain.model;

import java.math.BigDecimal;
import java.util.Map;

public final class EvaluationResult {

    private EvaluationResult() {
    }

    public record DecisionEvaluation(
            String violationCategory,
            BigDecimal violationProbability,
            BigDecimal severityScore,
            BigDecimal phishingProbability,
            BigDecimal sarcasmProbability,
            BigDecimal promptInjectionProbability,
            Map<Long, BigDecimal> customRuleProbabilities
    ) {
    }

    public record MediaEvaluation(
            String flaggedCategory,
            BigDecimal maxScore
    ) {
    }

    public record CombinedVerdict(
            ConfidenceZone confidenceZone,
            DetectionSource detectionSource,
            String violationCategory,
            BigDecimal confidenceScore,
            Long triggeredModerationRuleId,
            boolean promptInjectionFlagged
    ) {
    }
}
