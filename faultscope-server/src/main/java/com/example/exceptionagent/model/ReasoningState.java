package com.example.exceptionagent.model;

import java.util.List;

public record ReasoningState(
        List<String> hypotheses,
        List<ToolTask> nextTasks,
        String reasoningNote
) {
    public static ReasoningState of(List<String> hypotheses, List<ToolTask> nextTasks, String reasoningNote) {
        return new ReasoningState(List.copyOf(hypotheses), List.copyOf(nextTasks), reasoningNote);
    }
}
