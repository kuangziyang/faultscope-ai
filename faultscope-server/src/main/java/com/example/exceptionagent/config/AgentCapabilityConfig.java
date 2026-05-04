package com.example.exceptionagent.config;

public record AgentCapabilityConfig(
        String agentName,
        String key,
        String value,
        String description
) {
}
