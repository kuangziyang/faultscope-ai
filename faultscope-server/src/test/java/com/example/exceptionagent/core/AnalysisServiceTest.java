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
import com.example.exceptionagent.agentscope.AgentScopeRuntime;
import com.example.exceptionagent.evidence.InMemoryEvidenceBoard;
import com.example.exceptionagent.llm.MockLlmClient;
import com.example.exceptionagent.model.AgentRun;
import com.example.exceptionagent.model.ToolTask;
import com.example.exceptionagent.tool.CodeSearchProperties;
import com.example.exceptionagent.tool.CommandRunner;
import com.example.exceptionagent.tool.CommandWhitelist;
import com.example.exceptionagent.tool.ContainerCliTool;
import com.example.exceptionagent.tool.KnowledgeProperties;
import com.example.exceptionagent.tool.KnowledgeSearchTool;
import com.example.exceptionagent.tool.JvmDiagnosticTool;
import com.example.exceptionagent.tool.JvmProperties;
import com.example.exceptionagent.tool.LokiProperties;
import com.example.exceptionagent.tool.LokiQueryTool;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.junit.jupiter.api.extension.ExtendWith;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(OutputCaptureExtension.class)
class AnalysisServiceTest {
    @TempDir
    Path tempDir;

    @Test
    void diagnosesConnectionLeakWithCrossDomainEvidence(CapturedOutput output) throws Exception {
        InMemoryEvidenceBoard board = new InMemoryEvidenceBoard();
        Path source = tempDir.resolve("repo");
        Files.createDirectories(source.resolve("src/main/java/com/example/order"));
        Files.writeString(source.resolve("src/main/java/com/example/order/OrderService.java"), """
                package com.example.order;

                import javax.sql.DataSource;
                import java.sql.Connection;
                import java.sql.PreparedStatement;

                class OrderService {
                    void resetDemoData(DataSource dataSource) throws Exception {
                        Connection connection = dataSource.getConnection();
                        connection.setAutoCommit(false);
                        PreparedStatement statement = connection.prepareStatement("update order_item set status='INIT'");
                        statement.executeUpdate();
                    }
                }
                """);
        Path knowledgeDir = tempDir.resolve("kb");
        Files.createDirectories(knowledgeDir);
        Files.writeString(knowledgeDir.resolve("connection-leak.md"), """
                # 连接泄露排查

                - 先看连接池 abandon connection 或 removeAbandoned 日志。
                - 再沿 open stackTrace 定位借出连接的代码路径。
                - 检查 Connection / Statement 是否使用 try-with-resources 或 finally close。
                """);
        CodeSearchProperties codeProperties = new CodeSearchProperties("", source.toString(), "main", null, 2000, 8);
        ContainerCliTool cliTool = new ContainerCliTool(new CommandRunner(), new CommandWhitelist(), "missing-mysql", "root", "root", "missing-redis");
        LokiQueryTool lokiQueryTool = new LokiQueryTool(new LokiProperties("http://127.0.0.1:1", "{app=\"demo-service\"}", 5, 24));
        KnowledgeSearchTool knowledgeSearchTool = new KnowledgeSearchTool(new KnowledgeProperties(knowledgeDir.toString(), 10, 12000));
        JvmDiagnosticTool jvmDiagnosticTool = new JvmDiagnosticTool(new JvmProperties(null, null), new CommandRunner());
        MockLlmClient llmClient = new MockLlmClient() {
            @Override
            public String complete(String systemPrompt, String userPrompt) {
                if (systemPrompt.contains("targetAgent 只能是 KnowledgeAgent")) {
                    return """
                            {
                              "hypotheses": [],
                              "tasks": [
                                {
                                  "targetAgent": "KnowledgeAgent",
                                  "taskKind": "QUERY",
                                  "objective": "围绕 Druid abandon connection 和 OrderService.resetDemoData 栈帧检索常见原因、证据缺口和排查经验",
                                  "queries": ["abandon connection", "OrderService.resetDemoData", "JDBC Connection close"],
                                  "expectedSignals": ["knowledge_reference"],
                                  "hypothesisIds": [],
                                  "evidenceGaps": ["生成假设前需要参考常见原因和判定标准"],
                                  "acceptanceCriteria": ["返回常见候选假设、证据缺口、取证路径和反模式，不给最终根因"]
                                }
                              ],
                              "reasoningNote": "正式生成假设前先查询 LLM Wiki 经验"
                            }
                            """;
                }
                if (systemPrompt.contains("最终归因")) {
                    return """
                            {
                              "rootCause": "模型判断：OrderService.resetDemoData 手动获取 JDBC Connection 后未归还，触发 Druid abandon connection 回收日志",
                              "confidence": 0.9,
                              "repairSuggestions": ["改为 try-with-resources 管理 Connection 和 Statement", "在事务异常路径补充 rollback，并确保 finally 中 close 连接"],
                              "reasoningNote": "CodeAgent 命中 resetDemoData 中 getConnection 后无 close，日志证据显示 Druid 回收同一调用栈借出的连接"
                            }
                            """;
                }
                if (systemPrompt.contains("取证计划") || userPrompt.contains("取证计划")) {
                    return """
                            {
                              "hypotheses": ["H1: 代码中存在长时间持有数据库连接且未释放的路径", "H2: 数据库端存在长事务或锁等待导致连接持有过久"],
                              "tasks": [
                                {
                                  "targetAgent": "LogAgent",
                                  "objective": "查询输入相关日志",
                                  "queries": ["abandon connection", "DruidDataSource"],
                                  "expectedSignals": ["druid_abandoned_connection"],
                                  "hypothesisIds": ["H1", "H2"]
                                },
                                {
                                  "targetAgent": "CodeAgent",
                                  "objective": "按堆栈查找真实代码资源释放路径",
                                  "queries": ["OrderService", "resetDemoData", "getConnection", "close"],
                                  "expectedSignals": ["connection_not_closed"],
                                  "hypothesisIds": ["H1"]
                                },
                                {
                                  "targetAgent": "DatabaseAgent",
                                  "objective": "检查数据库连接和事务状态",
                                  "queries": ["show processlist", "select * from information_schema.innodb_trx"],
                                  "expectedSignals": ["long_transaction"],
                                  "hypothesisIds": ["H2"]
                                }
                              ],
                              "reasoningNote": "先让工具返回事实证据"
                            }
                            """;
                }
                return super.complete(systemPrompt, userPrompt);
            }
        };
        AgentRegistry registry = new AgentRegistry(
                new InputAgent(),
                new SupervisorAgent(llmClient),
                new KnowledgeAgent(knowledgeSearchTool),
                new LogAgent(lokiQueryTool),
                new CodeAgent(new CommandRunner(), codeProperties, null),
                new DatabaseAgent(cliTool),
                new RedisAgent(cliTool),
                new JvmOomAgent(jvmDiagnosticTool),
                new ReportAgent(llmClient)
        );
        AnalysisService service = new AnalysisService(board, registry, new AgentScopeRuntime());

        AnalysisResult result = service.analyze("""
                2026-05-03T20:23:31.007+08:00 ERROR 52812 --- [faultscope-demo-service] [troy-2066315072] com.alibaba.druid.pool.DruidDataSource   : abandon connection, owner thread: http-nio-8090-exec-1, connected at : 1777811000040, open stackTrace
                at java.base/java.lang.Thread.getStackTrace(Thread.java:2451)
                at com.alibaba.druid.pool.DruidDataSource.getConnectionDirect(DruidDataSource.java:1435)
                at com.alibaba.druid.pool.DruidDataSource.getConnection(DruidDataSource.java:1352)
                at com.alibaba.druid.pool.DruidDataSource.getConnection(DruidDataSource.java:1333)
                at com.alibaba.druid.pool.DruidDataSource.getConnection(DruidDataSource.java:81)
                at com.example.order.OrderService.resetDemoData(OrderService.java:32)
                at com.example.demo.DemoProblemController.reset(DemoProblemController.java:25)
                """);

        assertThat(result.task().status()).isEqualTo(TaskStatus.COMPLETED);
        assertThat(result.report().rootCause()).contains("Connection").contains("未归还");
        assertThat(result.report().confidence()).isGreaterThan(0.55);
        assertThat(result.evidence()).hasSizeGreaterThanOrEqualTo(4);
        assertThat(result.agentRuns()).extracting("agentName")
                .contains("InputAgent", "SupervisorAgent", "KnowledgeAgent", "LogAgent", "CodeAgent", "DatabaseAgent");
        assertThat(result.agentRuns())
                .filteredOn(run -> run.agentName().equals("SupervisorAgent"))
                .filteredOn(run -> run.summary().contains("第一轮取证计划"))
                .singleElement()
                .satisfies(run -> assertThat(run.tasks()).extracting(ToolTask::targetAgent)
                        .doesNotContain("KnowledgeAgent")
                        .contains("LogAgent", "CodeAgent", "DatabaseAgent"));
        assertThat(result.agentRuns().stream().map(run -> run.summary()).toList())
                .noneMatch(summary -> summary.contains("异常文本指向连接池回收异常"));
        assertThat(output.getOut())
                .contains("分析任务开始")
                .contains("总控生成取证计划")
                .contains("工具任务开始")
                .contains("最终归因生成完成")
                .contains("分析任务完成");
    }

    @Test
    void recordsDebugTraceForAgentInputsAndOutputs() throws Exception {
        InMemoryEvidenceBoard board = new InMemoryEvidenceBoard();
        Path source = tempDir.resolve("debug-trace-repo");
        Files.createDirectories(source);
        CodeSearchProperties codeProperties = new CodeSearchProperties("", source.toString(), "main", null, 2000, 8);
        MockLlmClient llmClient = new SinglePlanLlmClient();
        AnalysisService service = new AnalysisService(board, registry(codeProperties, llmClient, tempDir), new AgentScopeRuntime());

        AnalysisResult result = service.analyze("java.sql.SQLException: demo");

        assertThat(result.debugTraces())
                .anySatisfy(trace -> {
                    assertThat(trace.agentName()).isEqualTo("InputAgent");
                    assertThat(trace.phase()).isEqualTo("INPUT_PARSE");
                    assertThat(trace.fullInput()).contains("java.sql.SQLException");
                    assertThat(trace.fullOutput()).contains("输入解析完成");
                })
                .anySatisfy(trace -> {
                    assertThat(trace.agentName()).isEqualTo("SupervisorAgent");
                    assertThat(trace.phase()).isEqualTo("LLM_PLAN");
                    assertThat(trace.fullInput())
                            .contains("SYSTEM PROMPT")
                            .contains("USER PROMPT")
                            .contains("运行约束")
                            .contains("USER AnalysisService:");
                    assertThat(trace.fullOutput()).contains("\"hypotheses\"");
                });
    }

    @Test
    void stopsReasoningEarlyWhenSupervisorReturnsNoFollowupTasks() throws Exception {
        InMemoryEvidenceBoard board = new InMemoryEvidenceBoard();
        Path source = tempDir.resolve("early-stop-repo");
        Files.createDirectories(source.resolve("src/main/java/com/example/order"));
        Files.writeString(source.resolve("src/main/java/com/example/order/OrderService.java"), """
                package com.example.order;

                class OrderService {
                    void resetDemoData() {
                        dataSource.getConnection();
                    }
                }
                """);
        CodeSearchProperties codeProperties = new CodeSearchProperties("", source.toString(), "main", null, 2000, 8);
        CountingLlmClient llmClient = new CountingLlmClient(0);
        AnalysisService service = new AnalysisService(board, registry(codeProperties, llmClient, tempDir), new AgentScopeRuntime());

        AnalysisResult result = service.analyze("at com.example.order.OrderService.resetDemoData(OrderService.java:12)");

        assertThat(result.task().status()).isEqualTo(TaskStatus.COMPLETED);
        assertThat(result.agentRuns().stream().map(AgentRun::summary).toList())
                .anyMatch(summary -> summary.contains("H1 论证结果"));
        assertThat(result.agentRuns())
                .filteredOn(run -> run.agentName().equals("SupervisorAgent"))
                .anySatisfy(run -> {
                    assertThat(run.tasks()).isEmpty();
                    assertThat(run.reasoningNote()).contains("证据已足够");
                });
        assertThat(llmClient.followupCalls).isEqualTo(1);
    }

    @Test
    void continuesReasoningUntilConfiguredRoundLimit() throws Exception {
        InMemoryEvidenceBoard board = new InMemoryEvidenceBoard();
        Path source = tempDir.resolve("multi-round-repo");
        Files.createDirectories(source.resolve("src/main/java/com/example/order"));
        Files.writeString(source.resolve("src/main/java/com/example/order/OrderService.java"), """
                package com.example.order;

                class OrderService {
                    void resetDemoData() {
                        dataSource.getConnection();
                    }
                }
                """);
        CodeSearchProperties codeProperties = new CodeSearchProperties("", source.toString(), "main", null, 2000, 8);
        CountingLlmClient llmClient = new CountingLlmClient(10);
        AnalysisService service = new AnalysisService(board, registry(codeProperties, llmClient, tempDir),
                new AgentScopeRuntime(), null, new com.example.exceptionagent.config.SupervisorProperties(4));

        AnalysisResult result = service.analyze("at com.example.order.OrderService.resetDemoData(OrderService.java:12)");

        assertThat(result.task().status()).isEqualTo(TaskStatus.COMPLETED);
        assertThat(llmClient.followupCalls).isEqualTo(4);
        assertThat(result.agentRuns().stream().map(AgentRun::summary).toList())
                .anyMatch(summary -> summary.contains("H1 论证结果"));
    }

    @Test
    void configuredRoundLimitAppliesPerHypothesis() throws Exception {
        InMemoryEvidenceBoard board = new InMemoryEvidenceBoard();
        Path source = tempDir.resolve("per-hypothesis-round-repo");
        Files.createDirectories(source.resolve("src/main/java/com/example/order"));
        Files.writeString(source.resolve("src/main/java/com/example/order/OrderService.java"), """
                package com.example.order;

                class OrderService {
                    void resetDemoData() {
                        dataSource.getConnection();
                    }
                }
                """);
        CodeSearchProperties codeProperties = new CodeSearchProperties("", source.toString(), "main", null, 2000, 8);
        PerHypothesisRoundLlmClient llmClient = new PerHypothesisRoundLlmClient();
        AnalysisService service = new AnalysisService(board, registry(codeProperties, llmClient, tempDir),
                new AgentScopeRuntime(), null, new com.example.exceptionagent.config.SupervisorProperties(2));

        AnalysisResult result = service.analyze("at com.example.order.OrderService.resetDemoData(OrderService.java:12)");

        assertThat(result.task().status()).isEqualTo(TaskStatus.COMPLETED);
        assertThat(result.agentRuns().stream().map(AgentRun::summary).toList())
                .anyMatch(summary -> summary.contains("H1 论证结果"))
                .anyMatch(summary -> summary.contains("H2 论证结果"));
        assertThat(llmClient.h1Evaluations).isEqualTo(2);
        assertThat(llmClient.h2Evaluations).isEqualTo(1);
    }

    @Test
    void repeatedFollowupTasksDoNotSpinTheSameHypothesisForever() throws Exception {
        InMemoryEvidenceBoard board = new InMemoryEvidenceBoard();
        Path source = tempDir.resolve("repeat-loop-repo");
        Files.createDirectories(source.resolve("src/main/java/com/example/order"));
        Files.writeString(source.resolve("src/main/java/com/example/order/OrderService.java"), """
                package com.example.order;

                class OrderService {
                    void resetDemoData() {
                        dataSource.getConnection();
                    }
                }
                """);
        CodeSearchProperties codeProperties = new CodeSearchProperties("", source.toString(), "main", null, 2000, 8);
        RepeatedTaskLlmClient llmClient = new RepeatedTaskLlmClient();
        AnalysisService service = new AnalysisService(board, registry(codeProperties, llmClient, tempDir),
                new AgentScopeRuntime(), null, new com.example.exceptionagent.config.SupervisorProperties(4));

        AnalysisResult result = service.analyze("at com.example.order.OrderService.resetDemoData(OrderService.java:12)");

        assertThat(result.task().status()).isEqualTo(TaskStatus.COMPLETED);
        assertThat(llmClient.followupEvaluations).isEqualTo(1);
        assertThat(result.agentRuns().stream().map(AgentRun::summary).toList())
                .anyMatch(summary -> summary.contains("H1 论证结果"));
    }

    @Test
    void semanticallyRepeatedFollowupTasksDoNotSpinTheSameHypothesisForever() throws Exception {
        InMemoryEvidenceBoard board = new InMemoryEvidenceBoard();
        Path source = tempDir.resolve("semantic-repeat-loop-repo");
        Files.createDirectories(source.resolve("src/main/java/com/example/order"));
        Files.writeString(source.resolve("src/main/java/com/example/order/OrderService.java"), """
                package com.example.order;

                class OrderService {
                    void resetDemoData() {
                        dataSource.getConnection();
                    }
                }
                """);
        CodeSearchProperties codeProperties = new CodeSearchProperties("", source.toString(), "main", null, 2000, 8);
        SemanticRepeatedTaskLlmClient llmClient = new SemanticRepeatedTaskLlmClient();
        AnalysisService service = new AnalysisService(board, registry(codeProperties, llmClient, tempDir),
                new AgentScopeRuntime(), null, new com.example.exceptionagent.config.SupervisorProperties(4));

        AnalysisResult result = service.analyze("at com.example.order.OrderService.resetDemoData(OrderService.java:12)");

        assertThat(result.task().status()).isEqualTo(TaskStatus.COMPLETED);
        assertThat(llmClient.followupEvaluations).isEqualTo(1);
        assertThat(result.agentRuns().stream().map(AgentRun::summary).toList())
                .anyMatch(summary -> summary.contains("H1 论证结果"));
    }

    @Test
    void firstPlanDisplayAndExecutionUseTheSameSupervisorDecision() throws Exception {
        InMemoryEvidenceBoard board = new InMemoryEvidenceBoard();
        Path source = tempDir.resolve("single-plan-repo");
        Files.createDirectories(source.resolve("src/main/java/com/example/order"));
        Files.writeString(source.resolve("src/main/java/com/example/order/OrderService.java"), """
                package com.example.order;

                class OrderService {
                    void resetDemoData() {
                        dataSource.getConnection();
                    }
                }
                """);
        CodeSearchProperties codeProperties = new CodeSearchProperties("", source.toString(), "main", null, 2000, 8);
        SinglePlanLlmClient llmClient = new SinglePlanLlmClient();
        AnalysisService service = new AnalysisService(board, registry(codeProperties, llmClient, tempDir),
                new AgentScopeRuntime(), null, new com.example.exceptionagent.config.SupervisorProperties(1));

        AnalysisResult result = service.analyze("at com.example.order.OrderService.resetDemoData(OrderService.java:12)");

        assertThat(llmClient.initialPlanCalls).isEqualTo(1);
        assertThat(result.agentRuns())
                .filteredOn(run -> run.agentName().equals("SupervisorAgent"))
                .anySatisfy(run -> {
                    assertThat(run.summary()).contains("第一轮取证计划");
                    assertThat(run.hypotheses()).contains("需要用户补充信息");
                    assertThat(run.tasks()).isEmpty();
                    assertThat(run.reasoningNote()).contains("当前缺乏具体故障现象");
                });
        assertThat(result.agentRuns()).extracting("agentName").doesNotContain("CodeAgent");
    }

    @Test
    void skipsHypothesisWhenRequiredAgentCapabilityIsUnavailable() throws Exception {
        InMemoryEvidenceBoard board = new InMemoryEvidenceBoard();
        Path source = tempDir.resolve("capability-skip-repo");
        Files.createDirectories(source);
        CodeSearchProperties codeProperties = new CodeSearchProperties("", source.toString(), "main", null, 2000, 8);
        MockLlmClient llmClient = new MockLlmClient() {
            @Override
            public String complete(String systemPrompt, String userPrompt) {
                if (systemPrompt.contains("最终归因")) {
                    return """
                            {
                              "rootCause": "模型判断：配置假设缺少取证能力",
                              "confidence": 0.2,
                              "repairSuggestions": ["补充配置文件读取能力"],
                              "reasoningNote": "H1 被能力检查跳过"
                            }
                            """;
                }
                if (userPrompt.contains("请根据用户输入和证据摘要生成下一轮取证计划")) {
                    return """
                            {
                              "hypotheses": ["H1: Druid removeAbandonedTimeout 配置过短（能力不足：需要 ConfigAgent 读取配置文件）"],
                              "tasks": [
                                {
                                  "targetAgent": "ConfigAgent",
                                  "objective": "读取 application.yml 中 Druid removeAbandonedTimeout 配置",
                                  "queries": ["removeAbandonedTimeout", "spring.datasource.druid"],
                                  "expectedSignals": ["druid_timeout_config"],
                                  "hypothesisIds": ["H1"]
                                }
                              ],
                              "reasoningNote": "该假设需要配置取证能力"
                            }
                            """;
                }
                return super.complete(systemPrompt, userPrompt);
            }
        };
        AnalysisService service = new AnalysisService(board, registry(codeProperties, llmClient, tempDir), new AgentScopeRuntime());

        AnalysisResult result = service.analyze("DruidDataSource abandon connection");

        assertThat(result.agentRuns())
                .anySatisfy(run -> {
                    assertThat(run.agentName()).isEqualTo("SupervisorAgent");
                    assertThat(run.status()).isEqualTo("SKIPPED");
                    assertThat(run.reasoningNote()).contains("没有可执行的取证任务");
                });
        assertThat(result.agentRuns()).extracting(AgentRun::agentName).doesNotContain("ConfigAgent");
    }

    @Test
    void evidenceKeepsTheHypothesisIdsAssignedBySupervisorTask() throws Exception {
        InMemoryEvidenceBoard board = new InMemoryEvidenceBoard();
        Path source = tempDir.resolve("hypothesis-repo");
        Files.createDirectories(source.resolve("src/main/java/com/example/order"));
        Files.writeString(source.resolve("src/main/java/com/example/order/OrderService.java"), """
                package com.example.order;

                class OrderService {
                    void resetDemoData() throws Exception {
                        Connection connection = dataSource.getConnection();
                    }
                }
                """);
        CodeSearchProperties codeProperties = new CodeSearchProperties("", source.toString(), "main", null, 2000, 8);
        MockLlmClient llmClient = new MockLlmClient() {
            @Override
            public String complete(String systemPrompt, String userPrompt) {
                if (systemPrompt.contains("最终归因")) {
                    return """
                            {
                              "rootCause": "模型判断：等待更多证据",
                              "confidence": 0.5,
                              "repairSuggestions": ["继续排查"],
                              "reasoningNote": "测试假设标识透传"
                            }
                            """;
                }
                if (userPrompt.contains("请根据用户输入和证据摘要生成下一轮取证计划")) {
                    return """
                            {
                              "hypotheses": ["H1: 代码层存在连接未关闭"],
                              "tasks": [
                                {
                                  "targetAgent": "CodeAgent",
                                  "objective": "检查 resetDemoData 是否关闭 Connection",
                                  "queries": ["resetDemoData", "Connection"],
                                  "expectedSignals": ["missing_close"],
                                  "hypothesisIds": ["H1"]
                                }
                              ],
                              "reasoningNote": "按 H1 取证"
                            }
                            """;
                }
                if (userPrompt.contains("请只评估当前假设")) {
                    return """
                            {
                              "hypothesisId": "H1",
                              "status": "SUPPORTED",
                              "confidence": 0.8,
                              "stopReasoning": true,
                              "nextTasks": [],
                              "reasoningNote": "H1 证据已足够，CodeAgent 证据已绑定到 H1"
                            }
                            """;
                }
                if (userPrompt.contains("基于当前 EvidenceBoard")) {
                    return """
                            {
                              "hypotheses": ["H1: 代码层存在连接未关闭"],
                              "tasks": [],
                              "reasoningNote": "证据足够"
                            }
                            """;
                }
                return super.complete(systemPrompt, userPrompt);
            }
        };
        AnalysisService service = new AnalysisService(board, registry(codeProperties, llmClient, tempDir),
                new AgentScopeRuntime(), null, new com.example.exceptionagent.config.SupervisorProperties(2));

        AnalysisResult result = service.analyze("at com.example.order.OrderService.resetDemoData(OrderService.java:12)");

        assertThat(result.evidence())
                .filteredOn(item -> item.sourceAgent().equals("CodeAgent"))
                .allSatisfy(item -> assertThat(item.hypothesisIds()).containsExactly("H1"));
    }

    private AgentRegistry registry(CodeSearchProperties codeProperties, MockLlmClient llmClient, Path baseDir) {
        ContainerCliTool cliTool = new ContainerCliTool(new CommandRunner(), new CommandWhitelist(), "missing-mysql", "root", "root", "missing-redis");
        return new AgentRegistry(
                new InputAgent(),
                new SupervisorAgent(llmClient),
                new KnowledgeAgent(new KnowledgeSearchTool(new KnowledgeProperties(baseDir.toString(), 10, 12000))),
                new LogAgent(new LokiQueryTool(new LokiProperties("http://127.0.0.1:1", "{app=\"demo-service\"}", 5, 24))),
                new CodeAgent(new CommandRunner(), codeProperties, null),
                new DatabaseAgent(cliTool),
                new RedisAgent(cliTool),
                new JvmOomAgent(new JvmDiagnosticTool(new JvmProperties(null, null), new CommandRunner())),
                new ReportAgent(llmClient)
        );
    }

    private static class CountingLlmClient extends MockLlmClient {
        private final int followupsWithTasks;
        private int followupCalls;

        private CountingLlmClient(int followupsWithTasks) {
            this.followupsWithTasks = followupsWithTasks;
        }

        @Override
        public String complete(String systemPrompt, String userPrompt) {
            if (systemPrompt.contains("最终归因")) {
                return """
                        {
                          "rootCause": "模型判断：基于多轮取证形成结论",
                          "confidence": 0.8,
                          "repairSuggestions": ["继续由主控基于证据修复"],
                          "reasoningNote": "多轮论证结束"
                        }
                        """;
            }
            if (userPrompt.contains("请只评估当前假设")) {
                followupCalls++;
                if (followupCalls > followupsWithTasks) {
                    return """
                            {
                              "hypothesisId": "H1",
                              "status": "SUPPORTED",
                              "confidence": 0.82,
                              "stopReasoning": true,
                              "nextTasks": [],
                              "reasoningNote": "证据已足够"
                            }
                            """;
                }
                return evaluationJson(
                        "CodeAgent",
                        "继续按主控查询词补充代码证据第" + followupCalls + "轮",
                        "resetDemoData_round_" + followupCalls
                );
            }
            if (systemPrompt.contains("取证计划") || userPrompt.contains("取证计划")) {
                return planJson("CodeAgent", "按堆栈查找真实代码路径", "resetDemoData");
            }
            return super.complete(systemPrompt, userPrompt);
        }

        private String planJson(String agent, String objective, String query) {
            return """
                    {
                      "hypotheses": ["H1: 继续由主控判断是否需要更多证据"],
                      "tasks": [
                        {
                          "targetAgent": "%s",
                          "objective": "%s",
                          "queries": ["%s"],
                          "expectedSignals": ["code_snippet_found"],
                          "hypothesisIds": ["H1"]
                        }
                      ],
                      "reasoningNote": "继续论证"
                    }
                    """.formatted(agent, objective, query);
        }

        private String evaluationJson(String agent, String objective, String query) {
            return """
                    {
                      "hypothesisId": "H1",
                      "status": "INSUFFICIENT",
                      "confidence": 0.45,
                      "stopReasoning": false,
                      "nextTasks": [
                        {
                          "targetAgent": "%s",
                          "objective": "%s",
                          "queries": ["%s"],
                          "expectedSignals": ["code_snippet_found"],
                          "hypothesisIds": ["H1"]
                        }
                      ],
                      "reasoningNote": "继续论证"
                    }
                    """.formatted(agent, objective, query);
        }
    }

    private static class PerHypothesisRoundLlmClient extends MockLlmClient {
        private int h1Evaluations;
        private int h2Evaluations;

        @Override
        public String complete(String systemPrompt, String userPrompt) {
            if (systemPrompt.contains("最终归因")) {
                return """
                        {
                          "rootCause": "模型判断：H2 在 H1 用满轮次后仍被论证",
                          "confidence": 0.7,
                          "repairSuggestions": ["继续按假设顺序排查"],
                          "reasoningNote": "每个假设独立轮数"
                        }
                        """;
            }
            if (userPrompt.contains("请根据用户输入和证据摘要生成下一轮取证计划")) {
                return """
                        {
                          "hypotheses": ["H1: 代码连接未关闭", "H2: 数据库锁等待"],
                          "tasks": [
                            {
                              "targetAgent": "CodeAgent",
                              "objective": "检查连接关闭",
                              "queries": ["resetDemoData"],
                              "expectedSignals": ["missing_close"],
                              "hypothesisIds": ["H1"]
                            },
                            {
                              "targetAgent": "DatabaseAgent",
                              "objective": "检查锁等待",
                              "queries": ["show processlist"],
                              "expectedSignals": ["lock_wait"],
                              "hypothesisIds": ["H2"]
                            }
                          ],
                          "reasoningNote": "按两个假设分别论证"
                        }
                        """;
            }
            if (userPrompt.contains("当前假设：H1")) {
                h1Evaluations++;
                String objective = h1Evaluations == 1 ? "检查异常路径事务回滚" : "检查事务提交路径";
                String query = h1Evaluations == 1 ? "rollback SQLException" : "commit autoCommit";
                String signal = h1Evaluations == 1 ? "missing_rollback" : "missing_commit";
                return """
                        {
                          "hypothesisId": "H1",
                          "status": "INSUFFICIENT",
                          "confidence": 0.4,
                          "stopReasoning": false,
                          "nextTasks": [
                            {
                              "targetAgent": "CodeAgent",
                              "objective": "%s",
                              "queries": ["%s"],
                              "expectedSignals": ["%s"],
                              "hypothesisIds": ["H1"]
                            }
                          ],
                          "reasoningNote": "H1 仍需补证"
                        }
                        """.formatted(objective, query, signal);
            }
            if (userPrompt.contains("当前假设：H2")) {
                h2Evaluations++;
                return """
                        {
                          "hypothesisId": "H2",
                          "status": "REFUTED",
                          "confidence": 0.2,
                          "stopReasoning": false,
                          "nextTasks": [],
                          "reasoningNote": "H2 已完成评估"
                        }
                        """;
            }
            return super.complete(systemPrompt, userPrompt);
        }
    }

    private static class SinglePlanLlmClient extends MockLlmClient {
        private int initialPlanCalls;

        @Override
        public String complete(String systemPrompt, String userPrompt) {
            if (systemPrompt.contains("最终归因")) {
                return """
                        {
                          "rootCause": "模型判断：证据不足",
                          "confidence": 0.3,
                          "repairSuggestions": ["补充信息"],
                          "reasoningNote": "未执行工具"
                        }
                        """;
            }
            if (userPrompt.contains("请根据用户输入和证据摘要生成下一轮取证计划")) {
                initialPlanCalls++;
                if (initialPlanCalls == 1) {
                    return """
                            {
                              "hypotheses": ["需要用户补充信息"],
                              "tasks": [],
                              "reasoningNote": "当前缺乏具体故障现象"
                            }
                            """;
                }
                return """
                        {
                          "hypotheses": ["第二次规划不应出现"],
                          "tasks": [
                            {
                              "targetAgent": "CodeAgent",
                              "objective": "如果出现说明重复调用",
                              "queries": ["resetDemoData"],
                              "expectedSignals": ["code_snippet_found"]
                            }
                          ],
                          "reasoningNote": "重复规划"
                        }
                        """;
            }
            return super.complete(systemPrompt, userPrompt);
        }
    }

    private static class RepeatedTaskLlmClient extends MockLlmClient {
        private int followupEvaluations;

        @Override
        public String complete(String systemPrompt, String userPrompt) {
            if (systemPrompt.contains("最终归因")) {
                return """
                        {
                          "rootCause": "模型判断：重复取证需要停止",
                          "confidence": 0.6,
                          "repairSuggestions": ["避免重复下发同一取证命令"],
                          "reasoningNote": "检测到重复任务后应收敛"
                        }
                        """;
            }
            if (userPrompt.contains("请根据用户输入和证据摘要生成下一轮取证计划")) {
                return """
                        {
                          "hypotheses": ["H1: 代码层存在连接未关闭"],
                          "tasks": [
                            {
                              "targetAgent": "CodeAgent",
                              "objective": "检查 resetDemoData 是否关闭 Connection",
                              "queries": ["resetDemoData", "Connection.close"],
                              "expectedSignals": ["missing_close"],
                              "hypothesisIds": ["H1"]
                            }
                          ],
                          "reasoningNote": "按 H1 取证"
                        }
                        """;
            }
            if (userPrompt.contains("当前假设：H1")) {
                followupEvaluations++;
                return """
                        {
                          "hypothesisId": "H1",
                          "status": "INSUFFICIENT",
                          "confidence": 0.45,
                          "stopReasoning": false,
                          "nextTasks": [
                            {
                              "targetAgent": "CodeAgent",
                              "objective": "检查 resetDemoData 是否关闭 Connection",
                              "queries": ["resetDemoData", "Connection.close"],
                              "expectedSignals": ["missing_close"],
                              "hypothesisIds": ["H1"]
                            }
                          ],
                          "reasoningNote": "继续确认OrderService.resetDemoData方法及其调用链中是否存在隐式的连接关闭逻辑或资源管理机制"
                        }
                        """;
            }
            return super.complete(systemPrompt, userPrompt);
        }
    }

    private static class SemanticRepeatedTaskLlmClient extends MockLlmClient {
        private int followupEvaluations;

        @Override
        public String complete(String systemPrompt, String userPrompt) {
            if (systemPrompt.contains("最终归因")) {
                return """
                        {
                          "rootCause": "模型判断：语义重复取证需要停止",
                          "confidence": 0.6,
                          "repairSuggestions": ["避免重复确认同一取证意图"],
                          "reasoningNote": "检测到语义重复任务后应收敛"
                        }
                        """;
            }
            if (userPrompt.contains("请根据用户输入和证据摘要生成下一轮取证计划")) {
                return """
                        {
                          "hypotheses": ["H1: 代码层存在连接未关闭"],
                          "tasks": [
                            {
                              "targetAgent": "CodeAgent",
                              "objective": "检查 resetDemoData 方法是否关闭 Connection",
                              "queries": ["resetDemoData", "Connection.close"],
                              "expectedSignals": ["missing_close"],
                              "hypothesisIds": ["H1"]
                            }
                          ],
                          "reasoningNote": "按 H1 取证"
                        }
                        """;
            }
            if (userPrompt.contains("当前假设：H1")) {
                followupEvaluations++;
                return """
                        {
                          "hypothesisId": "H1",
                          "status": "INSUFFICIENT",
                          "confidence": 0.45,
                          "stopReasoning": false,
                          "nextTasks": [
                            {
                              "targetAgent": "CodeAgent",
                              "objective": "进一步确认OrderService.resetDemoData方法及其调用链中是否存在隐式的连接关闭逻辑或资源管理机制",
                              "queries": ["OrderService.resetDemoData 调用链", "隐式连接关闭", "资源管理机制"],
                              "expectedSignals": ["missing_close"],
                              "hypothesisIds": ["H1"]
                            }
                          ],
                          "reasoningNote": "继续确认同一资源释放缺口"
                        }
                        """;
            }
            return super.complete(systemPrompt, userPrompt);
        }
    }
}
