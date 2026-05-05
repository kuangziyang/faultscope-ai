package com.example.exceptionagent.agent;

import com.example.exceptionagent.evidence.InMemoryEvidenceBoard;
import com.example.exceptionagent.agentscope.ReActDomainAgentRunner;
import com.example.exceptionagent.llm.LlmClient;
import com.example.exceptionagent.model.AnalysisTask;
import com.example.exceptionagent.model.ToolTask;
import com.example.exceptionagent.tool.CodeSearchProperties;
import com.example.exceptionagent.tool.CommandRunner;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CodeAgentTest {
    @TempDir
    Path tempDir;

    @Test
    void usesAgentScopeReActToPlanAndCallReadonlyShellTool() throws Exception {
        Path source = tempDir.resolve("source");
        Files.createDirectories(source.resolve("src/main/java/com/example/payment"));
        Files.writeString(source.resolve("src/main/java/com/example/payment/PaymentGateway.java"), """
                package com.example.payment;

                class PaymentGateway {
                    void reconnectAfterTimeout() {
                    }
                }
                """);
        LlmClient plannerLlm = new LlmClient() {
            private int calls;

            @Override
            public String complete(String systemPrompt, String userPrompt) {
                calls++;
                if (calls == 1) {
                    return """
                            {
                              "tool": "shell_readonly",
                              "arguments": {
                                "command": ["rg", "-n", "PaymentGateway|reconnectAfterTimeout", "src"]
                              }
                            }
                            """;
                }
                return "CodeAgent 通过 shell_readonly 命中 PaymentGateway.reconnectAfterTimeout，作为网络超时重连逻辑证据。";
            }
        };
        CodeAgent agent = new CodeAgent(new CommandRunner(),
                new CodeSearchProperties("", source.toString(), "main", tempDir.resolve("cache"), 2000, 8),
                new ReActDomainAgentRunner(plannerLlm));
        AnalysisTask task = AnalysisTask.created("SocketTimeoutException");
        ToolTask toolTask = ToolTask.of("CodeAgent",
                "验证网络超时是否与业务重连逻辑有关",
                List.of("总控没有给具体代码符号"),
                List.of("code_context"));

        AgentOutput output = agent.run(new AgentContext(task, task.input(), new InMemoryEvidenceBoard(), toolTask));

        assertThat(output.evidence()).hasSize(1);
        assertThat(output.evidence().getFirst().excerpt()).contains("PaymentGateway", "reconnectAfterTimeout");
        assertThat(output.evidence().getFirst().signals()).contains("agentscope_react", "real_code_shell");
    }

    @Test
    void domainAgentPromptKeepsCodeAgentInsideItsEvidenceBoundary() throws Exception {
        Path source = tempDir.resolve("boundary-source");
        Files.createDirectories(source);
        class CapturingLlm implements LlmClient {
            private String systemPrompt = "";
            private String userPrompt = "";

            @Override
            public String complete(String systemPrompt, String userPrompt) {
                this.systemPrompt = systemPrompt;
                this.userPrompt = userPrompt;
                return """
                        {
                          "tool": "shell_readonly",
                          "arguments": {
                            "command": ["rg", "-n", "OrderService", "."]
                          }
                        }
                        """;
            }
        }
        CapturingLlm llm = new CapturingLlm();
        CodeAgent agent = new CodeAgent(new CommandRunner(),
                new CodeSearchProperties("", source.toString(), "main", tempDir.resolve("boundary-cache"), 2000, 8),
                new ReActDomainAgentRunner(llm));

        agent.run(new AgentContext(
                AnalysisTask.created("abandon connection"),
                "abandon connection",
                new InMemoryEvidenceBoard(),
                ToolTask.of("CodeAgent", "证明代码里是否存在连接关闭逻辑", List.of("OrderService"), List.of("missing_close"), List.of("H1"))
        ));

        assertThat(llm.systemPrompt)
                .contains("证据采集器 + 本域判断器")
                .contains("只能判断本领域事实是否成立")
                .contains("不要给最终根因")
                .contains("不能替总控做跨域判断")
                .contains("不能只回答“找到文件”或“命中代码”")
                .contains("本域立场：SUPPORTS / REFUTES / INSUFFICIENT / NEUTRAL")
                .contains("评判标准满足情况");
        assertThat(llm.userPrompt)
                .contains("Supervisor 下达任务")
                .contains("objective=证明代码里是否存在连接关闭逻辑")
                .contains("Supervisor 指定的取证对象或查询点")
                .doesNotContain("用户原始输入")
                .doesNotContain("EvidenceBoard：")
                .doesNotContain("abandon connection");
    }

    @Test
    void codeAgentPromptRequiresAtLeastOneReadonlyShellInspection() throws Exception {
        Path source = tempDir.resolve("required-search-source");
        Files.createDirectories(source.resolve("src/main/java/com/example/order"));
        Files.writeString(source.resolve("src/main/java/com/example/order/OrderService.java"), """
                package com.example.order;

                class OrderService {
                    void resetDemoData() {
                        dataSource.getConnection();
                    }
                }
                """);
        LlmClient plannerLlm = new LlmClient() {
            private int calls;

            @Override
            public String complete(String systemPrompt, String userPrompt) {
                calls++;
                if (calls == 1) {
                    return """
                            {
                              "tool": "shell_readonly",
                              "arguments": {
                                "command": ["rg", "-n", "OrderService|resetDemoData|getConnection", "src"]
                              }
                            }
                            """;
                }
                return "代码里命中 OrderService.resetDemoData，存在 getConnection() 但未看到 close()。";
            }
        };
        CodeAgent agent = new CodeAgent(new CommandRunner(),
                new CodeSearchProperties("", source.toString(), "main", tempDir.resolve("required-search-cache"), 2000, 8),
                new ReActDomainAgentRunner(plannerLlm));

        AgentOutput output = agent.run(new AgentContext(
                AnalysisTask.created("abandon connection"),
                "abandon connection",
                new InMemoryEvidenceBoard(),
                ToolTask.of("CodeAgent", "证明代码里是否存在连接关闭逻辑", List.of("OrderService.resetDemoData"), List.of("missing_close"), List.of("H1"))
        ));

        assertThat(output.evidence()).hasSize(1);
        assertThat(output.evidence().getFirst().summary()).contains("命中", "OrderService");
        assertThat(output.evidence().getFirst().signals()).contains("real_code_shell");
    }

    @Test
    void retriesWhenCodeAgentSummarizesWithoutCallingReadonlyShellTool() throws Exception {
        Path source = tempDir.resolve("tool-retry-source");
        Files.createDirectories(source.resolve("src/main/java/com/example/order"));
        StringBuilder file = new StringBuilder();
        for (int i = 1; i < 32; i++) {
            file.append("// filler ").append(i).append('\n');
        }
        file.append("Connection connection = dataSource.getConnection();\n");
        file.append("connection.setAutoCommit(false);\n");
        Files.writeString(source.resolve("src/main/java/com/example/order/OrderService.java"), file.toString());
        LlmClient retryingLlm = new LlmClient() {
            private int calls;

            @Override
            public String complete(String systemPrompt, String userPrompt) {
                calls++;
                if (calls == 1) {
                    return "未找到，代码中没有明显的长时间持有数据库连接未释放的逻辑。";
                }
                if (calls == 2) {
                    return """
                            {
                              "tool": "shell_readonly",
                              "arguments": {
                                "command": ["nl", "-ba", "src/main/java/com/example/order/OrderService.java"]
                              }
                            }
                            """;
                }
                return """
                        - 取证结果：找到，OrderService.java:32 附近存在与任务相关的代码事实。
                        - 本域立场：SUPPORTS
                        - 检索过程：shell_readonly 执行 nl -ba src/main/java/com/example/order/OrderService.java，查看 OrderService.java 第 32 行附近。
                        - 关键发现：src/main/java/com/example/order/OrderService.java:32 获取数据库连接；返回片段中未看到 close/finally/try-with-resources。
                        - 评判标准满足情况：满足“确认是否存在长时间持有数据库连接未释放”的代码事实标准。
                        - 未找到项：未看到调用方是否包裹事务。
                        - 建议下一步：总控可结合日志或数据库侧证据判断是否造成连接被放弃。
                        """;
            }
        };
        CodeAgent agent = new CodeAgent(new CommandRunner(),
                new CodeSearchProperties("", source.toString(), "main", tempDir.resolve("tool-retry-cache"), 2000, 8),
                new ReActDomainAgentRunner(retryingLlm));

        AgentOutput output = agent.run(new AgentContext(
                AnalysisTask.created("abandon connection"),
                "abandon connection",
                new InMemoryEvidenceBoard(),
                ToolTask.of("CodeAgent",
                        "检查 OrderService.java:32 代码行，确认是否存在长时间持有数据库连接未释放的情况。",
                        List.of("OrderService.java:32"),
                        List.of("missing_close"),
                        List.of("H1"))
        ));

        assertThat(output.evidence()).hasSize(1);
        assertThat(output.evidence().getFirst().stance()).isEqualTo("SUPPORTS");
        assertThat(output.evidence().getFirst().summary()).contains("本域立场：SUPPORTS", "检索过程", "评判标准满足情况");
        assertThat(output.evidence().getFirst().excerpt()).contains(
                "32\tConnection connection = dataSource.getConnection();",
                "33\tconnection.setAutoCommit(false);");
        assertThat(output.evidence().getFirst().signals()).contains("real_code_shell", "code_snippet_found");
    }

    @Test
    void codeSearchToolFindsNestedFileWhenModelOnlyKnowsFileName() throws Exception {
        Path source = tempDir.resolve("structured-code-search-source");
        Files.createDirectories(source.resolve("src/main/java/com/example/order"));
        Files.writeString(source.resolve("src/main/java/com/example/order/OrderService.java"), """
                package com.example.order;

                class OrderService {
                    void resetDemoData() {
                        Connection connection = dataSource.getConnection();
                    }
                }
                """);
        LlmClient plannerLlm = new LlmClient() {
            private int calls;

            @Override
            public String complete(String systemPrompt, String userPrompt) {
                calls++;
                if (calls == 1) {
                    return """
                            {
                              "tool": "code_search",
                              "arguments": {
                                "query": "OrderService.java"
                              }
                            }
                            """;
                }
                return "找到，code_search 定位到嵌套目录中的 OrderService.java。";
            }
        };
        CodeAgent agent = new CodeAgent(new CommandRunner(),
                new CodeSearchProperties("", source.toString(), "main", tempDir.resolve("structured-cache"), 2000, 8),
                new ReActDomainAgentRunner(plannerLlm));

        AgentOutput output = agent.run(new AgentContext(
                AnalysisTask.created("abandon connection"),
                "abandon connection",
                new InMemoryEvidenceBoard(),
                ToolTask.of("CodeAgent",
                        "检查 OrderService.java 代码，确认是否存在数据库连接获取逻辑。",
                        List.of("OrderService.java"),
                        List.of("code_context"),
                        List.of("H1"))
        ));

        assertThat(output.evidence()).hasSize(1);
        assertThat(output.evidence().getFirst().excerpt()).contains(
                "src/main/java/com/example/order/OrderService.java",
                "dataSource.getConnection()");
        assertThat(output.evidence().getFirst().signals()).contains("real_code_tool", "code_snippet_found");
    }

    @Test
    void codeAgentContinuesWithReadFileWhenSearchOnlyFindsMethodSignature() throws Exception {
        Path source = tempDir.resolve("continue-read-file-source");
        Files.createDirectories(source.resolve("src/main/java/com/example/order"));
        StringBuilder file = new StringBuilder("""
                package com.example.order;

                import java.sql.Connection;
                import java.sql.PreparedStatement;
                import java.sql.SQLException;

                class OrderService {
                """);
        for (int i = 8; i < 30; i++) {
            file.append("    // filler ").append(i).append('\n');
        }
        file.append("""
                    public void resetDemoData() throws SQLException {
                        Connection connection = dataSource.getConnection();
                        PreparedStatement statement = connection.prepareStatement("delete from orders");
                        statement.executeUpdate();
                    }
                }
                """);
        Files.writeString(source.resolve("src/main/java/com/example/order/OrderService.java"), file.toString());
        LlmClient plannerLlm = new LlmClient() {
            @Override
            public String complete(String systemPrompt, String userPrompt) {
                if (userPrompt.contains("代码工具已经返回以下真实结果")
                        && userPrompt.contains("OrderService.java:30")
                        && !userPrompt.contains("Connection connection = dataSource.getConnection();")) {
                    return """
                            {
                              "tool": "read_file",
                              "arguments": {
                                "path": "src/main/java/com/example/order/OrderService.java",
                                "line": 30
                              }
                            }
                            """;
                }
                if (userPrompt.contains("代码工具已经返回以下真实结果")
                        && userPrompt.contains("Connection connection = dataSource.getConnection();")) {
                    return """
                        - 取证结果：找到，OrderService.resetDemoData 存在数据库连接获取后未见释放的代码路径。
                        - 本域立场：SUPPORTS
                        - 检索过程：先 code_search 查询 resetDemoData 只命中方法签名；随后 read_file 读取 src/main/java/com/example/order/OrderService.java 第30行附近获得完整方法体。
                        - 关键发现：src/main/java/com/example/order/OrderService.java:31 调用 dataSource.getConnection() 获取 Connection；第32-33行执行 SQL；方法体内未看到 close()、DataSourceUtils.releaseConnection()、finally 或 try-with-resources。
                        - 评判标准满足情况：满足“发现任意执行路径未调用 close() 或等效释放方法则支持 H1”。
                        - 未找到项：未看到外层框架自动管理该手工获取的 Connection。
                        - 建议下一步：总控可结合运行日志确认该方法路径与故障时间一致。
                        """;
                }
                return """
                        {
                          "tool": "code_search",
                          "arguments": {
                            "query": "resetDemoData"
                          }
                        }
                        """;
            }
        };
        CodeAgent agent = new CodeAgent(new CommandRunner(),
                new CodeSearchProperties("", source.toString(), "main", tempDir.resolve("continue-read-file-cache"), 2000, 8),
                new ReActDomainAgentRunner(plannerLlm));

        AgentOutput output = agent.run(new AgentContext(
                AnalysisTask.created("abandon connection"),
                "abandon connection",
                new InMemoryEvidenceBoard(),
                ToolTask.of("CodeAgent",
                        "VERIFICATION",
                        "检查 OrderService.java 中 resetDemoData 方法（第32行附近）的数据库连接获取与释放逻辑，确认是否在 try-with-resources、finally 块或所有异常分支中调用了 Connection.close() 或 DataSourceUtils.releaseConnection()。",
                        List.of("OrderService.java", "resetDemoData", "getConnection", "close", "try-with-resources", "finally", "catch"),
                        List.of("connection_not_released"),
                        List.of("H1"),
                        List.of("OrderService.resetDemoData 是否存在连接未释放的代码路径"),
                        List.of("若发现任意一条执行路径未调用 close() 或等效释放方法，则支持 H1；若所有路径均显式释放，则 H1 可排除"))
        ));

        assertThat(output.evidence()).hasSize(1);
        assertThat(output.evidence().getFirst().stance()).isEqualTo("SUPPORTS");
        assertThat(output.evidence().getFirst().summary()).contains(
                "先 code_search 查询 resetDemoData",
                "随后 read_file",
                "未看到 close()");
        assertThat(output.evidence().getFirst().excerpt()).contains(
                "工具调用：code_search query=resetDemoData",
                "工具调用：read_file path=src/main/java/com/example/order/OrderService.java line=30",
                "Connection connection = dataSource.getConnection();");
    }

    @Test
    void codeAgentAcceptsCommonModelToolArgumentAliases() throws Exception {
        Path source = tempDir.resolve("argument-alias-source");
        Files.createDirectories(source.resolve("src/main/java/com/example/order"));
        Files.writeString(source.resolve("src/main/java/com/example/order/OrderService.java"), """
                package com.example.order;

                class OrderService {
                    void resetDemoData() {
                        Connection connection = dataSource.getConnection();
                    }
                }
                """);
        LlmClient plannerLlm = new LlmClient() {
            @Override
            public String complete(String systemPrompt, String userPrompt) {
                if (userPrompt.contains("Connection connection = dataSource.getConnection();")) {
                    return """
                            - 取证结果：找到，OrderService.resetDemoData 存在连接获取代码。
                            - 本域立场：SUPPORTS
                            - 检索过程：使用 code_search 的 file_pattern 参数限定 OrderService.java 并查询 resetDemoData。
                            - 关键发现：OrderService.java 中 resetDemoData 包含 dataSource.getConnection()。
                            - 评判标准满足情况：满足连接获取代码事实。
                            - 未找到项：释放路径需继续确认。
                            - 建议下一步：总控可要求检查完整释放路径。
                            """;
                }
                return """
                        {"tool":"code_search","arguments":{"query":"resetDemoData","file_pattern":"OrderService.java"}}
                        """;
            }
        };
        CodeAgent agent = new CodeAgent(new CommandRunner(),
                new CodeSearchProperties("", source.toString(), "main", tempDir.resolve("argument-alias-cache"), 2000, 8),
                new ReActDomainAgentRunner(plannerLlm));

        AgentOutput output = agent.run(new AgentContext(
                AnalysisTask.created("abandon connection"),
                "abandon connection",
                new InMemoryEvidenceBoard(),
                ToolTask.of("CodeAgent",
                        "VERIFICATION",
                        "检查 OrderService.java 中 resetDemoData 方法是否存在数据库连接获取代码。",
                        List.of("OrderService.java", "resetDemoData"),
                        List.of("connection_acquired"),
                        List.of("H_DEBUG"),
                        List.of("OrderService.resetDemoData 是否存在连接获取代码"),
                        List.of("找到 getConnection 调用"))
        ));

        assertThat(output.evidence()).hasSize(1);
        assertThat(output.evidence().getFirst().summary()).contains("本域立场：SUPPORTS");
        assertThat(output.evidence().getFirst().excerpt()).contains(
                "工具调用：code_search query=OrderService.java resetDemoData",
                "Connection connection = dataSource.getConnection();");
    }

    @Test
    void codeSearchToolSupportsResetDemoDataResourceClosureScenario() throws Exception {
        Path source = tempDir.resolve("resource-closure-source");
        Files.createDirectories(source.resolve("src/main/java/com/example/order"));
        Files.writeString(source.resolve("src/main/java/com/example/order/OrderService.java"), """
                package com.example.order;

                import java.sql.Connection;
                import java.sql.PreparedStatement;
                import java.sql.SQLException;

                class OrderService {
                    void resetDemoData() throws SQLException {
                        releaseLeakedTransactions();
                        Connection connection = dataSource.getConnection();
                        connection.setAutoCommit(false);
                        PreparedStatement statement = connection.prepareStatement("update order_item set status = 'INIT'");
                        statement.executeUpdate();
                    }

                    void releaseLeakedTransactions() {
                    }
                }
                """);
        LlmClient plannerLlm = new LlmClient() {
            private int calls;

            @Override
            public String complete(String systemPrompt, String userPrompt) {
                calls++;
                if (calls == 1) {
                    return """
                            {
                              "tool": "code_search",
                              "arguments": {
                                "query": "OrderService resetDemoData getConnection close"
                              }
                            }
                            """;
                }
                return "找到，resetDemoData 中存在 getConnection，但该方法片段未显示 close 或 try-with-resources。";
            }
        };
        CodeAgent agent = new CodeAgent(new CommandRunner(),
                new CodeSearchProperties("", source.toString(), "main", tempDir.resolve("resource-cache"), 2000, 8),
                new ReActDomainAgentRunner(plannerLlm));

        AgentOutput output = agent.run(new AgentContext(
                AnalysisTask.created("abandon connection"),
                "abandon connection",
                new InMemoryEvidenceBoard(),
                ToolTask.of("CodeAgent",
                        "检查 OrderService.java 中 resetDemoData 方法的代码，确认资源（如数据库连接）是否在所有执行路径上都被正确关闭。",
                        List.of("OrderService.java", "resetDemoData", "getConnection", "close"),
                        List.of("resource_not_closed", "method_body"),
                        List.of("H1"))
        ));

        assertThat(output.evidence()).hasSize(1);
        assertThat(output.evidence().getFirst().stance()).isEqualTo("NEUTRAL");
        assertThat(output.evidence().getFirst().summary()).contains("resetDemoData 中存在 getConnection");
        assertThat(output.evidence().getFirst().excerpt()).contains(
                "src/main/java/com/example/order/OrderService.java",
                "void resetDemoData()",
                "Connection connection = dataSource.getConnection()");
        assertThat(output.evidence().getFirst().signals()).contains("real_code_tool", "code_snippet_found");
    }

    @Test
    void codeSearchTreatsFileColonMethodAsMethodSnippetInsteadOfFileHeader() throws Exception {
        Path source = tempDir.resolve("file-colon-method-source");
        Files.createDirectories(source.resolve("src/main/java/com/example/order"));
        Files.writeString(source.resolve("src/main/java/com/example/order/OrderService.java"), """
                package com.example.order;

                import java.sql.Connection;

                class OrderService {
                    private DataSource dataSource;

                    void resetDemoData() throws Exception {
                        Connection connection = dataSource.getConnection();
                        connection.setAutoCommit(false);
                    }
                }
                """);
        LlmClient plannerLlm = new LlmClient() {
            private int calls;

            @Override
            public String complete(String systemPrompt, String userPrompt) {
                calls++;
                if (calls == 1) {
                    return """
                            {
                              "tool": "code_search",
                              "arguments": {
                                "query": "OrderService.java:resetDemoData"
                              }
                            }
                            """;
                }
                return """
                        - 取证结果：找到，code_search 定位到 OrderService.resetDemoData 方法体。
                        - 本域立场：SUPPORTS
                        - 检索过程：code_search 查询 OrderService.java:resetDemoData，命中 src/main/java/com/example/order/OrderService.java 的 resetDemoData 方法。
                        - 关键发现：src/main/java/com/example/order/OrderService.java:8 存在 dataSource.getConnection()；返回的方法片段中未看到 close/finally/try-with-resources。
                        - 评判标准满足情况：满足“发现未正确关闭数据库连接的代码逻辑”。
                        - 未找到项：未检查调用方是否另有统一资源释放机制。
                        - 建议下一步：总控可让 CodeAgent 继续查看调用方或事务边界。
                        """;
            }
        };
        CodeAgent agent = new CodeAgent(new CommandRunner(),
                new CodeSearchProperties("", source.toString(), "main", tempDir.resolve("file-colon-method-cache"), 2000, 8),
                new ReActDomainAgentRunner(plannerLlm));

        AgentOutput output = agent.run(new AgentContext(
                AnalysisTask.created("abandon connection"),
                "abandon connection",
                new InMemoryEvidenceBoard(),
                ToolTask.of("CodeAgent",
                        "VERIFICATION",
                        "审查 OrderService.java 中 resetDemoData 方法及其调用链，确认是否存在未正确关闭数据库连接的情况。",
                        List.of("OrderService.java:resetDemoData"),
                        List.of("resource_not_closed", "connection_not_closed"),
                        List.of("H2"),
                        List.of("OrderService 中是否存在未关闭的数据库连接"),
                        List.of("发现未正确关闭数据库连接的代码逻辑"))
        ));

        assertThat(output.evidence()).hasSize(1);
        assertThat(output.evidence().getFirst().stance()).isEqualTo("SUPPORTS");
        assertThat(output.evidence().getFirst().summary()).contains(
                "OrderService.resetDemoData",
                "dataSource.getConnection",
                "未看到 close");
        assertThat(output.evidence().getFirst().excerpt()).contains(
                "query=OrderService.java:resetDemoData",
                "void resetDemoData()",
                "Connection connection = dataSource.getConnection()");
    }

    @Test
    void codeAgentReportsResourceLeakFindingToSupervisorWhenToolOutputMatchesAcceptanceCriteria() throws Exception {
        Path source = tempDir.resolve("resource-report-source");
        Files.createDirectories(source.resolve("src/main/java/com/example/demo"));
        Files.createDirectories(source.resolve("src/main/java/com/example/order"));
        Files.writeString(source.resolve("src/main/java/com/example/demo/DemoProblemController.java"), """
                package com.example.demo;

                class DemoProblemController {
                    private OrderService orderService;
                    void reset() {
                        orderService.resetDemoData();
                    }
                }
                """);
        Files.writeString(source.resolve("src/main/java/com/example/order/OrderService.java"), """
                package com.example.order;

                import java.sql.Connection;
                import java.sql.PreparedStatement;
                import java.sql.SQLException;

                class OrderService {
                    void resetDemoData() throws SQLException {
                        releaseLeakedTransactions();
                        Connection connection = dataSource.getConnection();
                        connection.setAutoCommit(false);
                        PreparedStatement statement = connection.prepareStatement("update order_item set status = 'INIT'");
                        statement.executeUpdate();
                    }
                }
                """);
        LlmClient plannerLlm = new LlmClient() {
            private int calls;

            @Override
            public String complete(String systemPrompt, String userPrompt) {
                calls++;
                if (calls == 1) {
                    return """
                            {
                              "tool": "code_search",
                              "arguments": {
                                "query": "OrderService resetDemoData getConnection close"
                              }
                            }
                            """;
                }
                return """
                        - 取证结果：找到，命中 OrderService.resetDemoData 方法和数据库连接获取代码。
                        - 本域立场：SUPPORTS
                        - 检索过程：code_search 查询 OrderService resetDemoData getConnection close，命中 src/main/java/com/example/order/OrderService.java。
                        - 关键发现：src/main/java/com/example/order/OrderService.java:10 存在 dataSource.getConnection()；当前方法片段未看到 close/finally/try-with-resources。
                        - 评判标准满足情况：满足“找到 OrderService.resetDemoData 方法中未正确关闭数据库连接或资源泄漏的证据”。
                        - 未找到项：未看到外层框架是否统一托管该 Connection。
                        - 建议下一步：总控可结合 Druid abandon 日志验证该代码路径是否为故障路径。
                        """;
            }
        };
        CodeAgent agent = new CodeAgent(new CommandRunner(),
                new CodeSearchProperties("", source.toString(), "main", tempDir.resolve("resource-report-cache"), 2000, 8),
                new ReActDomainAgentRunner(plannerLlm));

        AgentOutput output = agent.run(new AgentContext(
                AnalysisTask.created("abandon connection"),
                "abandon connection",
                new InMemoryEvidenceBoard(),
                ToolTask.of("CodeAgent",
                        "VERIFICATION",
                        "审查 faultscope-demo-service 服务中 OrderService.resetDemoData 方法的代码，确认是否存在资源泄漏或未正确关闭数据库连接的情况。",
                        List.of("OrderService.java", "resetDemoData", "getConnection", "close"),
                        List.of("resource_not_closed", "connection_not_closed"),
                        List.of("H3"),
                        List.of("OrderService.resetDemoData 方法中是否存在资源泄漏或未正确关闭数据库连接的情况"),
                        List.of("找到 OrderService.resetDemoData 方法中未正确关闭数据库连接或资源泄漏的证据；如果存在，则支持 H3"))
        ));

        assertThat(output.evidence()).hasSize(1);
        assertThat(output.evidence().getFirst().stance()).isEqualTo("SUPPORTS");
        assertThat(output.evidence().getFirst().summary()).contains(
                "取证结果：找到",
                "OrderService.resetDemoData",
                "dataSource.getConnection",
                "未看到 close");
        assertThat(output.evidence().getFirst().excerpt()).contains(
                "工具调用：code_search",
                "query=OrderService resetDemoData getConnection close",
                "src/main/java/com/example/order/OrderService.java",
                "Connection connection = dataSource.getConnection()");
    }

    @Test
    void codeAgentRechecksInsufficientConclusionWhenSourceContextIsAvailable() throws Exception {
        Path source = tempDir.resolve("insufficient-recheck-source");
        Files.createDirectories(source.resolve("src/main/java/com/example/order"));
        Files.writeString(source.resolve("src/main/java/com/example/order/OrderService.java"), """
                package com.example.order;

                import java.sql.Connection;
                import java.sql.PreparedStatement;
                import java.sql.SQLException;

                class OrderService {
                    private final DataSource dataSource;

                    public void resetDemoData() throws SQLException {
                        releaseLeakedTransactions();
                        Connection connection = dataSource.getConnection();
                        connection.setAutoCommit(false);
                        PreparedStatement statement = connection.prepareStatement(\"\"\"
                                 update order_item
                                 set status = 'INIT'
                                 where order_id = ?
                                 \"\"\");
                        statement.setLong(1, 10086L);
                        statement.executeUpdate();
                    }
                }
                """);
        LlmClient plannerLlm = new LlmClient() {
            private int calls;

            @Override
            public String complete(String systemPrompt, String userPrompt) {
                calls++;
                if (calls == 1) {
                    return """
                            {"tool":"code_search","arguments":{"query":"resetDemoData"}}
                            """;
                }
                if (calls == 2) {
                    return """
                            - 取证结果：未找到，当前未成功定位到 OrderService.resetDemoData 方法的源码或其调用的 getConnection 相关资源管理逻辑。
                            - 本域立场：INSUFFICIENT
                            - 检索过程：连续调用 code_search，但认为方法体上下文不足。
                            - 关键发现：无
                            - 未找到项：resetDemoData 方法体内容缺失。
                            """;
                }
                if (calls == 3 && userPrompt.contains("代码工具已经返回以下真实结果")) {
                    return """
                            {"tool":"read_file","arguments":{"path":"src/main/java/com/example/order/OrderService.java","line":10}}
                            """;
                }
                if (calls >= 4 && userPrompt.contains("代码工具已经返回以下真实结果")) {
                    return """
                            - 取证结果：找到，OrderService.resetDemoData 存在 Connection 获取后未见释放的代码路径。
                            - 本域立场：SUPPORTS
                            - 检索过程：code_search 定位 resetDemoData，read_file 读取方法体并覆盖到方法结束。
                            - 关键发现：src/main/java/com/example/order/OrderService.java:12 获取 Connection；src/main/java/com/example/order/OrderService.java:14-20 使用该连接执行 SQL；src/main/java/com/example/order/OrderService.java:21 方法结束前未见 close/finally/try-with-resources。
                            - 未找到项：未看到等效释放方法。
                            """;
                }
                return """
                        - 取证结果：未找到，当前未成功定位到 OrderService.resetDemoData 方法的源码或其调用的 getConnection 相关资源管理逻辑。
                        - 本域立场：INSUFFICIENT
                        - 检索过程：连续调用 code_search 和 read_file，但认为方法体上下文不足。
                        - 关键发现：无
                        - 未找到项：resetDemoData 方法体内容缺失。
                        """;
            }
        };
        CodeAgent agent = new CodeAgent(new CommandRunner(),
                new CodeSearchProperties("", source.toString(), "main", tempDir.resolve("insufficient-recheck-cache"), 2000, 8),
                new ReActDomainAgentRunner(plannerLlm));

        AgentOutput output = agent.run(new AgentContext(
                AnalysisTask.created("abandon connection"),
                "abandon connection",
                new InMemoryEvidenceBoard(),
                ToolTask.of("CodeAgent",
                        "VERIFICATION",
                        "检查 OrderService.java 中 resetDemoData 方法的数据库连接获取与释放逻辑。",
                        List.of("OrderService.java", "resetDemoData", "getConnection", "close", "finally"),
                        List.of("connection_not_released"),
                        List.of("H1"),
                        List.of("OrderService.resetDemoData 是否存在连接未释放的代码路径"),
                        List.of("若发现任意一条执行路径未调用 close() 或等效释放方法，则支持 H1"))
        ));

        assertThat(output.evidence()).hasSize(1);
        assertThat(output.evidence().getFirst().stance()).isEqualTo("SUPPORTS");
        assertThat(output.evidence().getFirst().summary()).contains("本域立场：SUPPORTS", "未见 close");
        assertThat(output.evidence().getFirst().excerpt()).contains(
                "工具调用：read_file path=src/main/java/com/example/order/OrderService.java line=10",
                "statement.executeUpdate();",
                "src/main/java/com/example/order/OrderService.java:21");
    }
}
