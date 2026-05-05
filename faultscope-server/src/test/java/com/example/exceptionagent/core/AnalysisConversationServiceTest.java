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
import com.example.exceptionagent.config.DatabaseInitializer;
import com.example.exceptionagent.evidence.InMemoryEvidenceBoard;
import com.example.exceptionagent.llm.MockLlmClient;
import com.example.exceptionagent.model.AgentRun;
import com.example.exceptionagent.model.AnalysisTask;
import com.example.exceptionagent.model.EvidenceItem;
import com.example.exceptionagent.model.HypothesisEvaluation;
import com.example.exceptionagent.tool.CodeSearchProperties;
import com.example.exceptionagent.tool.CommandRunner;
import com.example.exceptionagent.tool.CommandWhitelist;
import com.example.exceptionagent.tool.ContainerCliTool;
import com.example.exceptionagent.tool.JvmDiagnosticTool;
import com.example.exceptionagent.tool.JvmProperties;
import com.example.exceptionagent.tool.KnowledgeProperties;
import com.example.exceptionagent.tool.KnowledgeSearchTool;
import com.example.exceptionagent.tool.LokiProperties;
import com.example.exceptionagent.tool.LokiQueryTool;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class AnalysisConversationServiceTest {
    @TempDir
    Path tempDir;

    @Test
    void asksUserForCodeConfigurationWhenCodePathIsMissing() {
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                "jdbc:h2:mem:conversation_test;MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        dataSource.setDriverClassName("org.h2.Driver");
        JdbcTemplate jdbcTemplate = new JdbcTemplate(dataSource);
        new DatabaseInitializer(jdbcTemplate).run(new DefaultApplicationArguments());

        CodeSearchProperties codeProperties = new CodeSearchProperties("", tempDir.resolve("missing").toString(),
                "main", tempDir.resolve("cache"), 2000, 8);
        ContainerCliTool cliTool = new ContainerCliTool(new CommandRunner(), new CommandWhitelist(),
                "missing-mysql", "root", "root", "missing-redis");
        AgentRegistry registry = new AgentRegistry(
                new InputAgent(),
                new SupervisorAgent(new MockLlmClient()),
                new KnowledgeAgent(new KnowledgeSearchTool(new KnowledgeProperties(tempDir.toString(), 10, 12000))),
                new LogAgent(new LokiQueryTool(new LokiProperties("http://127.0.0.1:1", "{app=\"demo\"}", 5, 24))),
                new CodeAgent(new CommandRunner(), codeProperties, null),
                new DatabaseAgent(cliTool),
                new RedisAgent(cliTool),
                new JvmOomAgent(new JvmDiagnosticTool(new JvmProperties(null, null), new CommandRunner())),
                new ReportAgent(new MockLlmClient())
        );
        AgentScopeRuntime agentScopeRuntime = new AgentScopeRuntime();
        AnalysisService analysisService = new AnalysisService(new InMemoryEvidenceBoard(), registry, agentScopeRuntime);
        AnalysisConversationService conversationService = new AnalysisConversationService(jdbcTemplate, analysisService);

        ConversationResult result = conversationService.start("""
                com.alibaba.druid.pool.DruidDataSource : abandon connection, open stackTrace
                at com.example.order.OrderService.resetDemoData(OrderService.java:32)
                """);

        ConversationResult completed = waitUntilFinished(conversationService, result.session().id());
        assertThat(completed.needsUserInput()).isTrue();
        assertThat(completed.session().status()).isEqualTo("NEED_USER_INPUT");
        assertThat(completed.question()).contains("当前证据不足").contains("traceId");
        assertThat(completed.analysis().task().status()).isEqualTo(TaskStatus.NEED_USER_INPUT);
        assertThat(completed.messages()).extracting("role").containsExactly("USER", "ASSISTANT");
        assertThat(agentScopeRuntime.messages(completed.session().id()))
                .extracting(message -> message.getRole().name())
                .contains("USER", "ASSISTANT");
    }

    @Test
    void startReturnsRunningSnapshotBeforeBackgroundAnalysisFinishes() throws Exception {
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                "jdbc:h2:mem:conversation_async_test;MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        dataSource.setDriverClassName("org.h2.Driver");
        JdbcTemplate jdbcTemplate = new JdbcTemplate(dataSource);
        new DatabaseInitializer(jdbcTemplate).run(new DefaultApplicationArguments());

        CountDownLatch analysisStarted = new CountDownLatch(1);
        CountDownLatch allowFinish = new CountDownLatch(1);
        AnalysisService slowAnalysisService = new AnalysisService(null, null, null) {
            @Override
            public AnalysisResult analyze(String input, String sessionId, AnalysisProgressListener progressListener) {
                AnalysisTask task = AnalysisTask.created(input).withStatus(TaskStatus.PLANNING);
                AnalysisResult planning = new AnalysisResult(
                        task,
                        new com.example.exceptionagent.model.AnalysisReport("分析进行中", 0, List.of(), List.of(), ""),
                        List.of(),
                        List.of(AgentRun.ok("SupervisorAgent", "总控正在规划取证"))
                );
                progressListener.onProgress(planning);
                analysisStarted.countDown();
                try {
                    allowFinish.await(3, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                AnalysisResult completed = new AnalysisResult(
                        task.withStatus(TaskStatus.COMPLETED),
                        new com.example.exceptionagent.model.AnalysisReport("后台分析完成", 0.88, List.of("证据 A"), List.of("修复 A"), "生成完成"),
                        List.of(),
                        List.of(AgentRun.ok("SupervisorAgent", "最终归因完成"))
                );
                progressListener.onProgress(completed);
                return completed;
            }
        };
        AnalysisConversationService conversationService = new AnalysisConversationService(
                jdbcTemplate,
                slowAnalysisService,
                Executors.newSingleThreadExecutor()
        );

        ConversationResult started = conversationService.start("模拟异常");

        assertThat(started.session().status()).isEqualTo("RUNNING");
        assertThat(started.analysis()).isNotNull();
        assertThat(started.analysis().task().status()).isIn(TaskStatus.CREATED, TaskStatus.PLANNING);
        assertThat(analysisStarted.await(1, TimeUnit.SECONDS)).isTrue();
        ConversationResult planning = conversationService.get(started.session().id());
        assertThat(planning.session().status()).isEqualTo("RUNNING");
        assertThat(planning.analysis().agentRuns()).extracting(AgentRun::summary).contains("总控正在规划取证");

        allowFinish.countDown();
        ConversationResult completed = waitUntilFinished(conversationService, started.session().id());
        assertThat(completed.session().status()).isEqualTo("COMPLETED");
        assertThat(completed.analysis().report().rootCause()).isEqualTo("后台分析完成");
        assertThat(completed.messages()).extracting("role").containsExactly("USER", "ASSISTANT");
    }

    @Test
    void doesNotAskForUserInputWhenHypothesisIsAlreadySupportedEvenIfFinalReportConfidenceFallbacks() {
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                "jdbc:h2:mem:conversation_supported_h_test;MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        dataSource.setDriverClassName("org.h2.Driver");
        JdbcTemplate jdbcTemplate = new JdbcTemplate(dataSource);
        new DatabaseInitializer(jdbcTemplate).run(new DefaultApplicationArguments());
        AnalysisService supportedAnalysisService = new AnalysisService(null, null, null) {
            @Override
            public AnalysisResult analyze(String input, String sessionId, AnalysisProgressListener progressListener) {
                AnalysisTask task = AnalysisTask.created(input).withStatus(TaskStatus.COMPLETED);
                EvidenceItem evidence = new EvidenceItem(
                        "e1", task.id(), "CodeAgent", "agentscope-shell-tool", "code",
                        "SUPPORTS", List.of("缺少资源释放事实"), List.of("找到未关闭连接路径"),
                        "检查 OrderService.resetDemoData 是否关闭 Connection",
                        "CodeAgent 找到 OrderService.java:32 附近存在 getConnection 且未发现 close/try-with-resources/finally 清理路径",
                        "OrderService.java:32 dataSource.getConnection();",
                        List.of("real_code_shell", "connection_not_closed"),
                        List.of("H2"),
                        0.86,
                        java.time.Instant.now()
                );
                AnalysisResult result = new AnalysisResult(
                        task,
                        new com.example.exceptionagent.model.AnalysisReport(
                                "模型未返回可解析最终归因",
                                0.30,
                                List.of("CodeAgent：" + evidence.summary()),
                                List.of("补充完整异常信息"),
                                "总控推理摘要：模型返回 JSON 字段解析失败"
                        ),
                        List.of(evidence),
                        List.of(AgentRun.hypothesisEvaluation(HypothesisEvaluation.of(
                                "H2", "SUPPORTED", 0.86, true, List.of(), "H2 已被 CodeAgent 根因证据支持"
                        )))
                );
                progressListener.onProgress(result);
                return result;
            }
        };
        AnalysisConversationService conversationService = new AnalysisConversationService(
                jdbcTemplate,
                supportedAnalysisService,
                Executors.newSingleThreadExecutor()
        );

        ConversationResult started = conversationService.start("DruidDataSource abandon connection");
        ConversationResult completed = waitUntilFinished(conversationService, started.session().id());

        assertThat(completed.needsUserInput()).isFalse();
        assertThat(completed.session().status()).isEqualTo("COMPLETED");
        assertThat(completed.analysis().task().status()).isEqualTo(TaskStatus.COMPLETED);
        assertThat(completed.messages()).extracting("role").containsExactly("USER", "ASSISTANT");
        assertThat(completed.messages().getLast().content()).isEqualTo("模型未返回可解析最终归因");
    }

    private ConversationResult waitUntilFinished(AnalysisConversationService conversationService, String sessionId) {
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        ConversationResult result;
        do {
            result = conversationService.get(sessionId);
            if (!result.session().status().equals("RUNNING")) {
                return result;
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return result;
            }
        } while (System.nanoTime() < deadline);
        return result;
    }
}
