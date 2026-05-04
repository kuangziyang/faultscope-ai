package com.example.exceptionagent.model;

import java.util.List;

public record ToolTask(
        String targetAgent,
        String taskKind,
        String objective,
        List<String> queries,
        List<String> expectedSignals,
        List<String> hypothesisIds,
        List<String> evidenceGaps,
        List<String> acceptanceCriteria
) {
    public static ToolTask of(String targetAgent, String objective, List<String> queries, List<String> expectedSignals) {
        return of(targetAgent, objective, queries, expectedSignals, List.of());
    }

    public static ToolTask of(String targetAgent, String objective, List<String> queries,
                              List<String> expectedSignals, List<String> hypothesisIds) {
        return of(targetAgent, "QUERY", objective, queries, expectedSignals, hypothesisIds, List.of(), List.of());
    }

    public static ToolTask of(String targetAgent, String taskKind, String objective, List<String> queries,
                              List<String> expectedSignals, List<String> hypothesisIds,
                              List<String> evidenceGaps, List<String> acceptanceCriteria) {
        return new ToolTask(
                targetAgent,
                normalizeTaskKind(taskKind),
                objective,
                List.copyOf(queries),
                List.copyOf(expectedSignals),
                List.copyOf(hypothesisIds),
                List.copyOf(evidenceGaps),
                List.copyOf(acceptanceCriteria)
        );
    }

    private static String normalizeTaskKind(String value) {
        if (value == null || value.isBlank()) {
            return "QUERY";
        }
        return switch (value.trim().toUpperCase()) {
            case "QUERY", "STATISTICS", "VERIFICATION", "JUDGEMENT" -> value.trim().toUpperCase();
            default -> "QUERY";
        };
    }
}
