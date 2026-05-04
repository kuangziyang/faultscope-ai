package com.example.exceptionagent.model;

import java.time.Instant;

public record AnalysisSession(
        String id,
        String title,
        String status,
        Instant createdAt,
        Instant updatedAt
) {
}
