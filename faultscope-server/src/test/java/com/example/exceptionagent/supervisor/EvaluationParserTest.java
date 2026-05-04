package com.example.exceptionagent.supervisor;

import com.example.exceptionagent.model.HypothesisEvaluation;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class EvaluationParserTest {

    @Test
    void shouldParseValidEvaluation() {
        EvaluationParser parser = new EvaluationParser();
        String json = """
                {"hypothesisId":"H1","status":"SUPPORTED","confidence":0.85,"stopReasoning":true,"nextTasks":[],"reasoningNote":"证据充分"}
                """;
        HypothesisEvaluation result = parser.parse(json, "H1");
        assertEquals("H1", result.hypothesisId());
        assertEquals("SUPPORTED", result.status());
        assertEquals(0.85, result.confidence());
        assertTrue(result.stopReasoning());
    }

    @Test
    void shouldReturnDefaultForInvalidJson() {
        EvaluationParser parser = new EvaluationParser();
        HypothesisEvaluation result = parser.parse("not json", "H1");
        assertEquals("H1", result.hypothesisId());
        assertEquals("INSUFFICIENT", result.status());
    }

    @Test
    void shouldHandleNullInput() {
        EvaluationParser parser = new EvaluationParser();
        HypothesisEvaluation result = parser.parse(null, "H1");
        assertEquals("H1", result.hypothesisId());
        assertEquals("INSUFFICIENT", result.status());
    }

    @Test
    void shouldClampConfidenceToValidRange() {
        EvaluationParser parser = new EvaluationParser();
        String json = """
                {"hypothesisId":"H1","status":"SUPPORTED","confidence":1.5,"stopReasoning":false,"nextTasks":[],"reasoningNote":"test"}
                """;
        HypothesisEvaluation result = parser.parse(json, "H1");
        assertEquals(1.0, result.confidence());
    }
}
