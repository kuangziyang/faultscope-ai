package com.example.exceptionagent.evaluator;

import java.util.List;

/**
 * Evaluator 的结构化评估结果。
 */
public record EvaluatorResult(
        String hypothesisId,
        List<EvidenceScoreResult> evidenceScores,
        double score,
        String verdict,
        double confidence,
        String reasoningNote
) {
    public static final String VERDICT_SUPPORTED = "SUPPORTED";
    public static final String VERDICT_REFUTED = "REFUTED";
    public static final String VERDICT_INSUFFICIENT = "INSUFFICIENT";

    /**
     * 从原始 LLM 输出解析创建结果。
     */
    public static EvaluatorResult from(
            String hypothesisId,
            List<EvidenceScoreResult> evidenceScores,
            double rawScore,
            String rawVerdict,
            String reasoningNote
    ) {
        double normalizedScore = normalizeScore(rawScore);
        double confidence = calculateConfidence(normalizedScore, evidenceScores);
        String verdict = normalizeVerdict(rawVerdict, normalizedScore);

        return new EvaluatorResult(
                hypothesisId,
                List.copyOf(evidenceScores),
                normalizedScore,
                verdict,
                confidence,
                reasoningNote
        );
    }

    /**
     * 铁证如山 - 直接强证据支持的最高分。
     */
    public static EvaluatorResult strongSupport(String hypothesisId, String evidenceId, String reasoning) {
        return new EvaluatorResult(
                hypothesisId,
                List.of(EvidenceScoreResult.strongDirect(evidenceId, reasoning)),
                100.0,
                VERDICT_SUPPORTED,
                0.95,
                reasoning
        );
    }

    /**
     * 证据明确反驳。
     */
    public static EvaluatorResult refuted(String hypothesisId, String evidenceId, String reasoning) {
        return new EvaluatorResult(
                hypothesisId,
                List.of(EvidenceScoreResult.contradict(evidenceId, reasoning)),
                0.0,
                VERDICT_REFUTED,
                0.90,
                reasoning
        );
    }

    /**
     * 证据不足，无法判断。
     */
    public static EvaluatorResult insufficient(String hypothesisId, String reasoning) {
        return new EvaluatorResult(
                hypothesisId,
                List.of(),
                50.0,
                VERDICT_INSUFFICIENT,
                0.30,
                reasoning
        );
    }

    private static double normalizeScore(double score) {
        return Math.max(0.0, Math.min(100.0, score));
    }

    private static String normalizeVerdict(String verdict, double normalizedScore) {
        if (verdict == null) {
            return normalizedScore >= 70 ? VERDICT_SUPPORTED
                    : normalizedScore <= 30 ? VERDICT_REFUTED
                    : VERDICT_INSUFFICIENT;
        }
        String upper = verdict.toUpperCase().trim();
        if (upper.contains("SUPPORT")) return VERDICT_SUPPORTED;
        if (upper.contains("REFUT")) return VERDICT_REFUTED;
        return VERDICT_INSUFFICIENT;
    }

    private static double calculateConfidence(double normalizedScore, List<EvidenceScoreResult> evidenceScores) {
        if (evidenceScores.isEmpty()) {
            return 0.3;
        }

        // 证据一致性强则置信度高
        long strongCount = evidenceScores.stream()
                .filter(e -> e.strength() == EvidenceStrength.STRONG)
                .count();
        double strongRatio = (double) strongCount / evidenceScores.size();

        // 直接证据多则置信度高
        long directCount = evidenceScores.stream()
                .filter(e -> e.relevance() == Relevance.DIRECT)
                .count();
        double directRatio = (double) directCount / evidenceScores.size();

        // 综合置信度
        double baseConfidence = normalizedScore / 100.0;
        double evidenceBonus = strongRatio * 0.1 + directRatio * 0.1;

        return Math.min(0.99, baseConfidence + evidenceBonus);
    }
}
