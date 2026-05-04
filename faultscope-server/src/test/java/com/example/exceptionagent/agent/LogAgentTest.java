package com.example.exceptionagent.agent;

import com.example.exceptionagent.agentscope.ReActDomainAgentRunner;
import com.example.exceptionagent.evidence.InMemoryEvidenceBoard;
import com.example.exceptionagent.llm.LlmClient;
import com.example.exceptionagent.model.AnalysisTask;
import com.example.exceptionagent.model.EvidenceItem;
import com.example.exceptionagent.model.ToolTask;
import com.example.exceptionagent.tool.LokiProperties;
import com.example.exceptionagent.tool.LokiQueryTool;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;

class LogAgentTest {

    @Test
    void returnsAgentEvidenceSummaryInsteadOfRawLokiJson() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/loki/api/v1/query_range", exchange -> {
            String body = """
                    {"status":"success","data":{"resultType":"streams","result":[{"stream":{"app":"faultscope-demo-service","logger":"com.alibaba.druid.pool.DruidDataSource","level":"error"},"values":[["1777872756451000000","2026-05-04T13:32:36.450+08:00 ERROR faultscope-demo-service [Druid-ConnectionPool-Destroy] com.alibaba.druid.pool.DruidDataSource : abandon connection, owner thread: http-nio-8090-exec-1, open stackTrace \\tat com.alibaba.druid.pool.DruidDataSource.getConnection(DruidDataSource.java:1352) \\tat com.example.order.OrderService.resetDemoData(OrderService.java:32) \\tat com.example.demo.DemoProblemController.reset(DemoProblemController.java:25) ownerThread current state is WAITING"]]}]}}
                    """;
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.setExecutor(Executors.newSingleThreadExecutor());
        server.start();
        try {
            LokiQueryTool queryTool = new LokiQueryTool(new LokiProperties(
                    "http://127.0.0.1:" + server.getAddress().getPort(),
                    "{app=\"faultscope-demo-service\"}",
                    20,
                    24
            ));
            LlmClient llmClient = new LlmClient() {
                private int calls;

                @Override
                public String complete(String systemPrompt, String userPrompt) {
                    calls++;
                    if (calls == 1) {
                        return """
                                {
                                  "tool": "loki_query",
                                  "arguments": {
                                    "queries": ["abandon connection", "DruidDataSource", "OrderService.resetDemoData", "http-nio-8090-exec-1"]
                                  }
                                }
                                """;
                    }
                    return "找到 Druid abandon connection 日志，栈帧指向 OrderService.resetDemoData(OrderService.java:32)。";
                }
            };
            LogAgent agent = new LogAgent(queryTool, new ReActDomainAgentRunner(llmClient));
            AnalysisTask task = AnalysisTask.created("""
                    2026-05-04T13:32:36.450+08:00 ERROR faultscope-demo-service
                    com.alibaba.druid.pool.DruidDataSource : abandon connection
                    at com.example.order.OrderService.resetDemoData(OrderService.java:32)
                    """);
            ToolTask toolTask = ToolTask.of("LogAgent",
                    "围绕 Druid abandon connection 查询 Loki 日志",
                    List.of("abandon connection", "DruidDataSource", "OrderService.resetDemoData"),
                    List.of("druid_abandoned_connection_log", "connection_checkout_stack"));

            AgentOutput output = agent.run(new AgentContext(task, task.input(), new InMemoryEvidenceBoard(), toolTask));

            EvidenceItem evidence = output.evidence().getFirst();
            assertThat(evidence.summary()).contains("找到", "Druid", "OrderService.resetDemoData(OrderService.java:32)");
            assertThat(evidence.excerpt()).contains("未找到", "traceId");
            assertThat(evidence.excerpt()).doesNotContain("\"status\":\"success\"", "\"resultType\":\"streams\"");
            assertThat(evidence.signals()).contains("druid_abandoned_connection", "loki_entries_found");
        } finally {
            server.stop(0);
        }
    }
}
