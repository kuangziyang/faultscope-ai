package com.example.exceptionagent.model;

import java.util.List;

public record HypothesisEvaluation(
        String hypothesisId,
        String status,
        double confidence,
        boolean stopReasoning,
        List<ToolTask> nextTasks,
        String reasoningNote
) {
    public static HypothesisEvaluation of(String hypothesisId, String status, double confidence,
                                          boolean stopReasoning, List<ToolTask> nextTasks, String reasoningNote) {
        return new HypothesisEvaluation(hypothesisId, status, confidence, stopReasoning,
                List.copyOf(nextTasks), reasoningNote);
    }
}
