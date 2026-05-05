package com.example.exceptionagent.supervisor.prompt;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PromptBuilderTest {

    @Test
    void shouldBuildValidPlanPrompt() {
        PlanPromptBuilder builder = new PlanPromptBuilder();
        String prompt = builder.build("test input", "evidence summary", "knowledge summary");
        assertTrue(prompt.contains("JSON"));
        assertTrue(prompt.contains("system prompt"));
        assertTrue(prompt.contains("test input"));
        assertTrue(prompt.contains("evidence summary"));
        assertFalse(prompt.contains("knowledge summary"));
    }

    @Test
    void shouldKeepPlanUserPromptFocusedOnRuntimeInput() {
        PlanPromptBuilder builder = new PlanPromptBuilder();
        String prompt = builder.build("test input", "evidence summary");

        assertFalse(prompt.contains("\"targetAgent\""));
        assertFalse(prompt.contains("唯一可用的 targetAgent"));
        assertFalse(prompt.contains("工具能力说明"));
        assertFalse(prompt.contains("每个假设必须是单一"));
        assertTrue(prompt.contains("用户输入："));
        assertTrue(prompt.contains("EvidenceBoard："));
        assertFalse(prompt.contains("KnowledgeContext："));
    }

    @Test
    void shouldBuildValidEvaluationPrompt() {
        EvaluationPromptBuilder builder = new EvaluationPromptBuilder();
        String prompt = builder.build("H1", "数据库锁等待超时", java.util.List.of(), "test input", "evidence summary");
        assertTrue(prompt.contains("H1"));
        assertTrue(prompt.contains("数据库锁等待超时"));
        assertTrue(prompt.contains("SUPPORTED"));
    }

    @Test
    void shouldReturnSystemPromptForPlan() {
        PlanPromptBuilder builder = new PlanPromptBuilder();
        String systemPrompt = builder.systemPrompt();
        assertTrue(systemPrompt.contains("JSON"));
        assertTrue(systemPrompt.contains("推理"));
        assertTrue(systemPrompt.contains("原子根因假设"));
        assertTrue(systemPrompt.contains("现象证据"));
        assertTrue(systemPrompt.contains("唯一可用的 targetAgent"));
        assertTrue(systemPrompt.contains("CodeAgent 查本地/仓库代码、配置文件、启动参数"));
        assertTrue(systemPrompt.contains("objective 会作为子 Agent 的主要行动目标"));
        assertTrue(systemPrompt.contains("不读取用户原始输入和完整 EvidenceBoard"));
        assertTrue(systemPrompt.contains("给 CodeAgent 的 objective 应说明要查看的类/方法/调用链/配置文件"));
        assertTrue(systemPrompt.contains("给 LogAgent 的 objective 应说明要检索的服务/时间窗口/logger/线程/traceId/异常短语"));
        assertTrue(systemPrompt.contains("KnowledgeAgent 的 LLM Wiki 经验摘要"));
        assertTrue(systemPrompt.contains("默认生成 3 到 5 个候选假设"));
    }

    @Test
    void shouldReturnSystemPromptForEvaluation() {
        EvaluationPromptBuilder builder = new EvaluationPromptBuilder();
        String systemPrompt = builder.systemPrompt();
        assertTrue(systemPrompt.contains("阶段性论证"));
        assertTrue(systemPrompt.contains("假设"));
        assertTrue(systemPrompt.contains("没有 SUPPORTS"));
        assertTrue(systemPrompt.contains("错误日志或堆栈只算现象证据"));
    }
}
