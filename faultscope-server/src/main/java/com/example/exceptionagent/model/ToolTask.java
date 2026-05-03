package com.example.exceptionagent.model;

import java.util.List;

public record ToolTask(
        String targetAgent,
        String objective,
        List<String> queries,
        List<String> expectedSignals
) {
    public static ToolTask of(String targetAgent, String objective, List<String> queries, List<String> expectedSignals) {
        return new ToolTask(targetAgent, objective, List.copyOf(queries), List.copyOf(expectedSignals));
    }
}
