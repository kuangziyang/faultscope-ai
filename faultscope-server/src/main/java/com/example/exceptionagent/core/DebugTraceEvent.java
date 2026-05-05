package com.example.exceptionagent.core;

import java.time.Instant;
import java.util.UUID;

public record DebugTraceEvent(
        String id,
        String phase,
        String agentName,
        String action,
        String inputPreview,
        String outputPreview,
        String fullInput,
        String fullOutput,
        long elapsedMs,
        String status,
        String error,
        Instant createdAt
) {
    public static DebugTraceEvent of(String phase, String agentName, String action,
                                     String fullInput, String fullOutput,
                                     long elapsedMs, String status, String error) {
        return new DebugTraceEvent(
                UUID.randomUUID().toString(),
                phase,
                agentName,
                action,
                preview(fullInput),
                preview(fullOutput),
                fullInput == null ? "" : fullInput,
                fullOutput == null ? "" : fullOutput,
                elapsedMs,
                status,
                error == null ? "" : error,
                Instant.now()
        );
    }

    private static String preview(String value) {
        if (value == null || value.isBlank()) {
            return "";
        }
        String normalized = value.replace('\r', ' ').replace('\n', ' ').replaceAll("\\s+", " ").trim();
        return normalized.length() > 180 ? normalized.substring(0, 180) + "..." : normalized;
    }
}
