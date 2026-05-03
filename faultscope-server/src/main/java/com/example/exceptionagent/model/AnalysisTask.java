package com.example.exceptionagent.model;

import com.example.exceptionagent.core.TaskStatus;

import java.time.Instant;
import java.util.UUID;

public record AnalysisTask(
        String id,
        TaskStatus status,
        String input,
        Instant createdAt,
        Instant updatedAt
) {
    public static AnalysisTask created(String input) {
        Instant now = Instant.now();
        return new AnalysisTask(UUID.randomUUID().toString(), TaskStatus.CREATED, input, now, now);
    }

    public AnalysisTask withStatus(TaskStatus status) {
        return new AnalysisTask(id, status, input, createdAt, Instant.now());
    }
}
