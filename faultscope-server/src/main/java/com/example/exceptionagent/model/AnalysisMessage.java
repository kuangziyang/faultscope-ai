package com.example.exceptionagent.model;

import java.time.Instant;

public record AnalysisMessage(
        String id,
        String sessionId,
        String role,
        String content,
        Instant createdAt
) {
}
