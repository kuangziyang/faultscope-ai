package com.example.exceptionagent.agent;

import com.example.exceptionagent.llm.LlmClient;

import java.util.List;

public class ReportAgent implements DiagnosisAgent {
    private final LlmClient llmClient;

    public ReportAgent(LlmClient llmClient) {
        this.llmClient = llmClient;
    }

    @Override
    public String name() {
        return "ReportAgent";
    }

    @Override
    public AgentOutput run(AgentContext context) {
        String report = llmClient.complete("""
                你负责把 Java 异常根因分析写成报告。请基于证据摘要输出：
                1. 最可能根因
                2. 关键证据
                3. 修复建议
                """, context.board().summary(context.task().id(), 6000).text());
        return AgentOutput.of("报告已生成：" + compact(report), List.of(), List.of());
    }

    private String compact(String text) {
        if (text == null || text.isBlank()) {
            return "模型未返回报告";
        }
        return text.length() > 260 ? text.substring(0, 260) + "..." : text;
    }
}
