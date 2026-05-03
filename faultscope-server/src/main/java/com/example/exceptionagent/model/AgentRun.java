package com.example.exceptionagent.model;

import java.time.Instant;

public record AgentRun(String agentName, String status, String summary, Instant createdAt) {
    public static AgentRun ok(String agentName, String summary) {
        return new AgentRun(agentName, "COMPLETED", summary, Instant.now());
    }
}
