package com.example.exceptionagent.agent;

import com.example.exceptionagent.evidence.InMemoryEvidenceBoard;
import com.example.exceptionagent.llm.LlmClient;
import com.example.exceptionagent.model.AnalysisTask;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ReportAgentTest {

    @Test
    void keepsFullModelReportWithoutEllipsisTruncation() {
        String longEvidence = """
                ### 异常根因分析报告

                #### 1. 最可能根因
                OrderService.resetDemoData 方法中获取了 Druid 数据源连接，但没有正确关闭该连接。

                #### 2. 关键证据
                - **CodeAgent**:
                  - 命中 OrderService.resetDemoData 方法。
                  - 第 32 行调用 dataSource.getConnection() 获取连接。
                  - 方法体内没有 try-with-resources、finally close 或 connection.close()。
                  - 调用链 DemoProblemController.reset -> OrderService.resetDemoData 与日志栈一致。
                - **LogAgent**:
                  - 命中 DruidDataSource abandon connection 日志。
                  - open stackTrace 指向 OrderService.resetDemoData(OrderService.java:32)。

                #### 3. 修复建议
                使用 try-with-resources 包裹 Connection 和 Statement，并在异常路径显式 rollback。
                """;
        LlmClient llmClient = (systemPrompt, userPrompt) -> longEvidence;
        ReportAgent agent = new ReportAgent(llmClient);
        AnalysisTask task = AnalysisTask.created("Druid abandon connection");

        AgentOutput output = agent.run(new AgentContext(task, task.input(), new InMemoryEvidenceBoard()));

        assertThat(output.summary()).contains("OrderService.resetDemoData(OrderService.java:32)");
        assertThat(output.summary()).contains("try-with-resources 包裹 Connection 和 Statement");
        assertThat(output.summary()).doesNotContain("...");
    }
}
