package com.example.exceptionagent.agent;

public interface DiagnosisAgent {
    String name();

    AgentOutput run(AgentContext context);
}
