package com.example.exceptionagent.supervisor;

import com.example.exceptionagent.model.ReasoningState;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PlanParserTest {

    @Test
    void shouldParseValidPlanJson() {
        PlanParser parser = new PlanParser();
        String json = """
                {"hypotheses":["H1: 锁等待超时","H2: 连接池耗尽"],"tasks":[],"reasoningNote":"初始分析"}
                """;
        ReasoningState result = parser.parse(json);
        assertEquals(2, result.hypotheses().size());
        assertEquals("初始分析", result.reasoningNote());
    }

    @Test
    void shouldReturnEmptyForInvalidJson() {
        PlanParser parser = new PlanParser();
        ReasoningState result = parser.parse("not json");
        assertTrue(result.hypotheses().isEmpty());
    }

    @Test
    void shouldHandleNullInput() {
        PlanParser parser = new PlanParser();
        ReasoningState result = parser.parse(null);
        assertTrue(result.hypotheses().isEmpty());
        assertTrue(result.reasoningNote().contains("为空"));
    }

    @Test
    void shouldParsePlanWithTasks() {
        PlanParser parser = new PlanParser();
        String json = """
                {"hypotheses":["H1: 锁等待超时"],"tasks":[{"targetAgent":"LogAgent","taskKind":"QUERY","objective":"查询日志","queries":["ERROR"],"expectedSignals":[],"hypothesisIds":["H1"],"evidenceGaps":[],"acceptanceCriteria":[]}],"reasoningNote":"有任务"}
                """;
        ReasoningState result = parser.parse(json);
        assertEquals(1, result.hypotheses().size());
        assertEquals(1, result.nextTasks().size());
        assertEquals("LogAgent", result.nextTasks().get(0).targetAgent());
    }
}
