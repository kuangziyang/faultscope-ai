package com.example.exceptionagent.agent;

import com.example.exceptionagent.model.EvidenceItem;

import java.util.List;

public record AgentOutput(String summary, List<EvidenceItem> evidence, List<String> recommendedAgents) {
    public static AgentOutput of(String summary, List<EvidenceItem> evidence, List<String> recommendedAgents) {
        return new AgentOutput(summary, evidence, recommendedAgents);
    }
}
