package com.example.exceptionagent.model;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record EvidenceItem(
        String id,
        String taskId,
        String sourceAgent,
        String sourceTool,
        String type,
        String artifactKind,
        String stance,
        List<String> evidenceGaps,
        List<String> acceptanceCriteria,
        String task,
        String summary,
        String excerpt,
        List<String> signals,
        List<String> hypothesisIds,
        double confidence,
        Instant createdAt
) {
    public static EvidenceItem create(String taskId, String sourceAgent, String sourceTool, String type,
                                      String summary, String excerpt, List<String> signals, double confidence) {
        return create(taskId, sourceAgent, sourceTool, type, "", summary, excerpt, signals, confidence);
    }

    public static EvidenceItem create(String taskId, String sourceAgent, String sourceTool, String type,
                                      String task, String summary, String excerpt, List<String> signals, double confidence) {
        return create(taskId, sourceAgent, sourceTool, type, "WORK_LOG", "NEUTRAL",
                List.of(), List.of(), task, summary, excerpt, signals, confidence);
    }

    public static EvidenceItem create(String taskId, String sourceAgent, String sourceTool, String type,
                                      String artifactKind, String stance, List<String> evidenceGaps,
                                      List<String> acceptanceCriteria, String task, String summary,
                                      String excerpt, List<String> signals, double confidence) {
        return new EvidenceItem(UUID.randomUUID().toString(), taskId, sourceAgent, sourceTool, type,
                normalizeArtifactKind(artifactKind), normalizeStance(stance), List.copyOf(evidenceGaps),
                List.copyOf(acceptanceCriteria), task, summary, excerpt, List.copyOf(signals),
                List.of(), confidence, Instant.now());
    }

    public EvidenceItem withHypothesisIds(List<String> hypothesisIds) {
        return new EvidenceItem(id, taskId, sourceAgent, sourceTool, type, artifactKind, stance,
                evidenceGaps, acceptanceCriteria, task, summary, excerpt, signals,
                List.copyOf(hypothesisIds), confidence, createdAt);
    }

    public EvidenceItem asEvidence(String stance) {
        return new EvidenceItem(id, taskId, sourceAgent, sourceTool, type, "EVIDENCE", normalizeStance(stance),
                evidenceGaps, acceptanceCriteria, task, summary, excerpt, signals,
                hypothesisIds, confidence, createdAt);
    }

    private static String normalizeArtifactKind(String value) {
        if (value == null || value.isBlank()) {
            return "WORK_LOG";
        }
        return switch (value.trim().toUpperCase()) {
            case "EVIDENCE", "FACT", "WORK_LOG" -> value.trim().toUpperCase();
            default -> "WORK_LOG";
        };
    }

    private static String normalizeStance(String value) {
        if (value == null || value.isBlank()) {
            return "NEUTRAL";
        }
        return switch (value.trim().toUpperCase()) {
            case "SUPPORTS", "REFUTES", "NEUTRAL" -> value.trim().toUpperCase();
            default -> "NEUTRAL";
        };
    }
}
