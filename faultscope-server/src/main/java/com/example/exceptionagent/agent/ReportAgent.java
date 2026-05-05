package com.example.exceptionagent.agent;

import com.example.exceptionagent.core.DebugTraceContext;
import com.example.exceptionagent.core.DebugTraceEvent;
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
        String systemPrompt = """
                你负责把 Java 异常根因分析写成报告。请基于证据摘要输出：
                1. 最可能根因
                2. 关键证据
                3. 修复建议
                """;
        String userPrompt = context.board().summary(context.task().id(), 6000).text();
        long startedAt = System.nanoTime();
        String report = llmClient.complete(systemPrompt, userPrompt);
        DebugTraceContext.record(DebugTraceEvent.of(
                "LLM_REPORT",
                name(),
                "报告生成模型调用",
                "SYSTEM PROMPT:\n" + systemPrompt + "\n\nUSER PROMPT:\n" + userPrompt,
                report,
                Math.max(0, (System.nanoTime() - startedAt) / 1_000_000),
                "SUCCESS",
                ""
        ));
        return AgentOutput.of("报告已生成：" + normalize(report), List.of(), List.of());
    }

    private String normalize(String text) {
        if (text == null || text.isBlank()) {
            return "模型未返回报告";
        }
        return text.strip();
    }
}
