package com.example.exceptionagent.core;

import com.example.exceptionagent.agent.AgentRegistry;
import com.example.exceptionagent.agent.CodeAgent;
import com.example.exceptionagent.agent.DatabaseAgent;
import com.example.exceptionagent.agent.InputAgent;
import com.example.exceptionagent.agent.JvmOomAgent;
import com.example.exceptionagent.agent.KnowledgeAgent;
import com.example.exceptionagent.agent.LogAgent;
import com.example.exceptionagent.agent.RedisAgent;
import com.example.exceptionagent.agent.ReportAgent;
import com.example.exceptionagent.agent.SupervisorAgent;
import com.example.exceptionagent.evidence.InMemoryEvidenceBoard;
import com.example.exceptionagent.llm.MockLlmClient;
import com.example.exceptionagent.tool.CodeSearchProperties;
import com.example.exceptionagent.tool.CommandRunner;
import com.example.exceptionagent.tool.CommandWhitelist;
import com.example.exceptionagent.tool.ContainerCliTool;
import com.example.exceptionagent.tool.DemoToolGateway;
import com.example.exceptionagent.tool.GitCodeSearchTool;
import com.example.exceptionagent.tool.LokiProperties;
import com.example.exceptionagent.tool.LokiQueryTool;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AnalysisServiceTest {

    @Test
    void diagnosesOomWithCrossDomainEvidence() {
        InMemoryEvidenceBoard board = new InMemoryEvidenceBoard();
        DemoToolGateway tools = new DemoToolGateway();
        GitCodeSearchTool codeSearchTool = new GitCodeSearchTool(
                new CodeSearchProperties("", "main", null, 2000, 8),
                new CommandRunner()
        );
        ContainerCliTool cliTool = new ContainerCliTool(new CommandRunner(), new CommandWhitelist(), "missing-mysql", "root", "root", "missing-redis");
        LokiQueryTool lokiQueryTool = new LokiQueryTool(new LokiProperties("http://127.0.0.1:1", "{app=\"demo-service\"}", 5));
        AgentRegistry registry = new AgentRegistry(
                new InputAgent(),
                new SupervisorAgent(new MockLlmClient()),
                new KnowledgeAgent(tools),
                new LogAgent(tools, lokiQueryTool),
                new CodeAgent(tools, codeSearchTool),
                new DatabaseAgent(tools, cliTool),
                new RedisAgent(tools, cliTool),
                new JvmOomAgent(tools),
                new ReportAgent(new MockLlmClient())
        );
        AnalysisService service = new AnalysisService(board, registry);

        AnalysisResult result = service.analyze("""
                2026-05-03 10:21:43 ERROR demo-service java.lang.OutOfMemoryError: Java heap space
                at com.example.export.ExportService.exportAll(ExportService.java:88)
                traceId=abc-123
                """);

        assertThat(result.task().status()).isEqualTo(TaskStatus.COMPLETED);
        assertThat(result.report().rootCause()).contains("导出接口一次性加载超大结果集");
        assertThat(result.report().confidence()).isGreaterThan(0.7);
        assertThat(result.evidence()).hasSizeGreaterThanOrEqualTo(5);
        assertThat(result.agentRuns()).extracting("agentName")
                .contains("InputAgent", "SupervisorAgent", "LogAgent", "JvmOomAgent", "CodeAgent", "DatabaseAgent", "ReportAgent");
    }
}
