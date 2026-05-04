package com.example.exceptionagent.evaluator;

import java.util.List;

/**
 * 单条证据的评分结果。
 */
public record EvidenceScoreResult(
        String evidenceId,
        Relevance relevance,
        EvidenceStrength strength,
        String reasoning
) {
    /**
     * 创建强证据评分（直接+强证明力）。
     */
    public static EvidenceScoreResult strongDirect(String evidenceId, String reasoning) {
        return new EvidenceScoreResult(evidenceId, Relevance.DIRECT, EvidenceStrength.STRONG, reasoning);
    }

    /**
     * 创建间接证据评分。
     */
    public static EvidenceScoreResult moderateIndirect(String evidenceId, String reasoning) {
        return new EvidenceScoreResult(evidenceId, Relevance.INDIRECT, EvidenceStrength.MODERATE, reasoning);
    }

    /**
     * 创建矛盾证据评分。
     */
    public static EvidenceScoreResult contradict(String evidenceId, String reasoning) {
        return new EvidenceScoreResult(evidenceId, Relevance.CONTRADICT, EvidenceStrength.STRONG, reasoning);
    }

    /**
     * 创建无关证据评分。
     */
    public static EvidenceScoreResult neutral(String evidenceId, String reasoning) {
        return new EvidenceScoreResult(evidenceId, Relevance.NEUTRAL, EvidenceStrength.WEAK, reasoning);
    }
}
