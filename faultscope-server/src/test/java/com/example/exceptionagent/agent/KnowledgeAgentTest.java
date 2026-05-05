package com.example.exceptionagent.agent;

import com.example.exceptionagent.agentscope.ReActDomainAgentRunner;
import com.example.exceptionagent.evidence.InMemoryEvidenceBoard;
import com.example.exceptionagent.llm.LlmClient;
import com.example.exceptionagent.model.AnalysisTask;
import com.example.exceptionagent.model.ToolTask;
import com.example.exceptionagent.tool.KnowledgeProperties;
import com.example.exceptionagent.tool.KnowledgeSearchTool;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class KnowledgeAgentTest {
    @TempDir
    Path tempDir;

    @Test
    void reactKnowledgeAgentReturnsExperienceSummaryNotEvidenceCollectionWording() {
        class CapturingLlm implements LlmClient {
            private String systemPrompt = "";
            private String userPrompt = "";

            @Override
            public String complete(String systemPrompt, String userPrompt) {
                this.systemPrompt = systemPrompt;
                this.userPrompt = userPrompt;
                return """
                        命中卡片：连接池资源生命周期
                        常见候选原因：资源未释放；资源持有时间过长；阈值配置不匹配
                        判断依据：abandon connection 通常表示连接持有超过连接池回收阈值
                        需要补齐的信息：代码资源释放路径、连接池参数、数据库等待状态
                        排查经验：让总控分别调度 CodeAgent、LogAgent、DatabaseAgent 验证具体事实
                        """;
            }
        }
        CapturingLlm llm = new CapturingLlm();
        KnowledgeAgent agent = new KnowledgeAgent(
                new KnowledgeSearchTool(new KnowledgeProperties(tempDir.toString(), 10, 12000)),
                new ReActDomainAgentRunner(llm));
        AnalysisTask task = AnalysisTask.created("DruidDataSource abandon connection");
        ToolTask toolTask = ToolTask.of(
                "KnowledgeAgent",
                "QUERY",
                "围绕 DruidDataSource abandon connection 检索常见原因和排查经验",
                List.of("DruidDataSource", "abandon connection", "OrderService.resetDemoData"),
                List.of("common_hypotheses", "investigation_experience"),
                List.of(),
                List.of("生成假设前需要参考的常见原因"),
                List.of("返回候选原因、判断依据、需要补齐的信息和排查经验，不给最终根因")
        );

        AgentOutput output = agent.run(new AgentContext(task, task.input(), new InMemoryEvidenceBoard(), toolTask));

        assertThat(llm.systemPrompt)
                .contains("知识卡片检索器 + 经验提炼器")
                .contains("不是事实取证 Agent")
                .contains("常见候选原因")
                .doesNotContain("取证结果：找到/未找到");
        assertThat(llm.userPrompt)
                .contains("知识检索任务")
                .contains("知识库命中只代表经验参考")
                .doesNotContain("你必须围绕 evidenceGaps 取证");
        assertThat(output.summary())
                .contains("LLM Wiki 经验检索完成")
                .doesNotContain("取证完成");
        assertThat(output.evidence()).singleElement().satisfies(evidence -> {
            assertThat(evidence.stance()).isEqualTo("NEUTRAL");
            assertThat(evidence.summary()).contains("知识经验摘要", "常见候选原因");
            assertThat(evidence.summary()).doesNotContain("取证摘要", "未返回取证摘要");
            assertThat(evidence.signals()).contains("pre_plan_knowledge", "knowledge_reference");
        });
    }
}
