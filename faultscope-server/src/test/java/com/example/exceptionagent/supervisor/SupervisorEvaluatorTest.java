package com.example.exceptionagent.supervisor;

import com.example.exceptionagent.evaluator.EvaluatorResult;
import com.example.exceptionagent.model.EvidenceItem;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class SupervisorEvaluatorTest {

    @Test
    void shouldReturnInsufficientForEmptyEvidence() {
        SupervisorEvaluator evaluator = new SupervisorEvaluator(null);
        EvaluatorResult result = evaluator.evaluate("H1", "数据库锁等待超时", List.of());
        assertEquals("INSUFFICIENT", result.verdict());
        assertEquals(0.3, result.confidence());
    }

    @Test
    void shouldEvaluateWithEvidence() {
        SupervisorEvaluator evaluator = new SupervisorEvaluator(null);
        EvidenceItem evidence = new EvidenceItem(
                "e1", "task1", "LogAgent", "LokiQueryTool", "LOG",
                "artifact", "SUPPORT", List.of(), List.of(),
                "查询日志", "发现 ERROR 日志", "ERROR日志内容",
                List.of("ERROR"), List.of("H1"),
                0.8, Instant.now()
        );
        EvaluatorResult result = evaluator.evaluate("H1", "数据库锁等待超时", List.of(evidence));
        assertNotNull(result);
        assertEquals("H1", result.hypothesisId());
        assertFalse(result.evidenceScores().isEmpty());
    }

    @Test
    void shouldCalculateConfidenceBasedOnEvidenceCount() {
        SupervisorEvaluator evaluator = new SupervisorEvaluator(null);
        EvidenceItem evidence1 = new EvidenceItem(
                "e1", "task1", "LogAgent", "LokiQueryTool", "LOG",
                "artifact", "SUPPORT", List.of(), List.of(),
                "查询日志", "发现 ERROR 日志", "ERROR日志内容",
                List.of("ERROR"), List.of("H1"),
                0.8, Instant.now()
        );
        EvidenceItem evidence2 = new EvidenceItem(
                "e2", "task1", "DatabaseAgent", "ContainerCliTool", "DB",
                "artifact", "SUPPORT", List.of(), List.of(),
                "查询数据库", "发现锁等待", "数据库锁日志",
                List.of("lock"), List.of("H1"),
                0.9, Instant.now()
        );
        EvaluatorResult result = evaluator.evaluate("H1", "数据库锁等待超时", List.of(evidence1, evidence2));
        assertTrue(result.confidence() > 0.5);
    }
}