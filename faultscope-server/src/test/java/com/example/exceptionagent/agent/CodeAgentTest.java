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

            @Override
            public String complete(String systemPrompt, String userPrompt) {
                this.systemPrompt = systemPrompt;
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
                .contains("不能替总控做跨域判断");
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
}
