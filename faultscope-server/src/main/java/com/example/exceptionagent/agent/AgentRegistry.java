package com.example.exceptionagent.agent;

import java.util.Arrays;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

public class AgentRegistry {
    private final InputAgent inputAgent;
    private final SupervisorAgent supervisorAgent;
    private final ReportAgent reportAgent;
    private final Map<String, DiagnosisAgent> agents;

    public AgentRegistry(InputAgent inputAgent, SupervisorAgent supervisorAgent, KnowledgeAgent knowledgeAgent,
                         LogAgent logAgent, CodeAgent codeAgent, DatabaseAgent databaseAgent, RedisAgent redisAgent,
                         JvmOomAgent jvmOomAgent, ReportAgent reportAgent) {
        this.inputAgent = inputAgent;
        this.supervisorAgent = supervisorAgent;
        this.reportAgent = reportAgent;
        this.agents = Arrays.stream(new DiagnosisAgent[]{
                inputAgent, supervisorAgent, knowledgeAgent, logAgent, codeAgent, databaseAgent, redisAgent, jvmOomAgent, reportAgent
        }).collect(Collectors.toMap(DiagnosisAgent::name, Function.identity()));
    }

    public InputAgent inputAgent() {
        return inputAgent;
    }

    public SupervisorAgent supervisorAgent() {
        return supervisorAgent;
    }

    public ReportAgent reportAgent() {
        return reportAgent;
    }

    public DiagnosisAgent get(String name) {
        return agents.get(name);
    }
}
