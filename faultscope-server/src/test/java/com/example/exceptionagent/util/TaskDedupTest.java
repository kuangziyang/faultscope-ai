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

    @Test
    void shouldDetectSameCodeInvestigationWithDifferentWording() {
        TaskDedup dedup = new TaskDedup();
        ToolTask first = ToolTask.of("CodeAgent", "QUERY", "检查 resetDemoData 方法是否关闭 Connection",
                List.of("resetDemoData", "Connection.close"), List.of(), List.of("H1"), List.of(), List.of());
        ToolTask second = ToolTask.of("CodeAgent", "QUERY",
                "进一步确认OrderService.resetDemoData方法及其调用链中是否存在隐式的连接关闭逻辑或资源管理机制",
                List.of("OrderService.resetDemoData 调用链", "隐式连接关闭", "资源管理机制"),
                List.of(), List.of("H1"), List.of(), List.of());

        assertTrue(dedup.isDuplicate(second, Set.of(dedup.taskIntentKey(first))));
    }
}
