package com.example.exceptionagent.agent;

import com.example.exceptionagent.model.EvidenceItem;
import com.example.exceptionagent.tool.DemoToolGateway;

import java.util.List;

public class KnowledgeAgent implements DiagnosisAgent {
    private final DemoToolGateway tools;

    public KnowledgeAgent(DemoToolGateway tools) {
        this.tools = tools;
    }

    @Override
    public String name() {
        return "KnowledgeAgent";
    }

    @Override
    public AgentOutput run(AgentContext context) {
        EvidenceItem evidence = EvidenceItem.create(context.task().id(), name(), "knowledge-base", "knowledge",
                tools.knowledge(context.input()), tools.knowledge(context.input()), List.of("oom", "large_result_set"), 0.78);
        return AgentOutput.of("知识库返回 OOM 排查方向", List.of(evidence), List.of());
    }
}
