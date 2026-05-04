package com.example.exceptionagent.util;

import com.example.exceptionagent.model.ToolTask;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;

class TaskDedupTest {

    @Test
    void shouldDetectExactDuplicate() {
        TaskDedup dedup = new TaskDedup();
        ToolTask task = ToolTask.of("LogAgent", "QUERY", "查询错误日志", List.of("ERROR"), List.of(), List.of("H1"), List.of(), List.of());
        // taskIntentKey produces sorted anchors: "error h1 log agent 查询错误日志"
        String existingKey = dedup.taskIntentKey(task);
        assertTrue(dedup.isDuplicate(task, Set.of(existingKey)));
    }

    @Test
    void shouldAllowDifferentAgent() {
        TaskDedup dedup = new TaskDedup();
        ToolTask logTask = ToolTask.of("LogAgent", "QUERY", "查询错误日志", List.of("ERROR"), List.of(), List.of("H1"), List.of(), List.of());
        ToolTask codeTask = ToolTask.of("CodeAgent", "QUERY", "查询错误日志", List.of("ERROR"), List.of(), List.of("H1"), List.of(), List.of());
        // CodeAgent has different agent name, should not be duplicate even with same error/h1
        String logKey = dedup.taskIntentKey(logTask);
        assertFalse(dedup.isDuplicate(codeTask, Set.of(logKey)));
    }

    @Test
    void shouldDetectSemanticDuplicate() {
        TaskDedup dedup = new TaskDedup();
        ToolTask task = ToolTask.of("LogAgent", "QUERY", "查询 ERROR 日志", List.of("ERROR"), List.of(), List.of("H1"), List.of(), List.of());
        // Same intent but slightly different wording
        String existingKey = dedup.taskIntentKey(task);
        assertTrue(dedup.isDuplicate(task, Set.of(existingKey)));
    }
}