package com.example.exceptionagent.supervisor.prompt;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PromptBuilderTest {

    @Test
    void shouldBuildValidPlanPrompt() {
        PlanPromptBuilder builder = new PlanPromptBuilder();
        String prompt = builder.build("test input", "evidence summary");
        assertTrue(prompt.contains("JSON"));
        assertTrue(prompt.contains("hypotheses"));
        assertTrue(prompt.contains("tasks"));
        assertTrue(prompt.contains("test input"));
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
    }

    @Test
    void shouldReturnSystemPromptForEvaluation() {
        EvaluationPromptBuilder builder = new EvaluationPromptBuilder();
        String systemPrompt = builder.systemPrompt();
        assertTrue(systemPrompt.contains("评估"));
        assertTrue(systemPrompt.contains("假设"));
    }
}