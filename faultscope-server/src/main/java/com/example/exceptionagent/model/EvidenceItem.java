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
        String summary,
        String excerpt,
        List<String> signals,
        double confidence,
        Instant createdAt
) {
    public static EvidenceItem create(String taskId, String sourceAgent, String sourceTool, String type,
                                      String summary, String excerpt, List<String> signals, double confidence) {
        return new EvidenceItem(UUID.randomUUID().toString(), taskId, sourceAgent, sourceTool, type,
                summary, excerpt, List.copyOf(signals), confidence, Instant.now());
    }
}
