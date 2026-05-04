package com.example.exceptionagent.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "supervisor")
public record SupervisorProperties(int maxReasoningRounds) {
    public SupervisorProperties {
        if (maxReasoningRounds <= 0) {
            maxReasoningRounds = 3;
        }
    }
}
