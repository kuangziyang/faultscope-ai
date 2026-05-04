package com.example.exceptionagent.supervisor;

import com.example.exceptionagent.model.ReasoningState;
import com.example.exceptionagent.model.ToolTask;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;

public class PlanParser {
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    public ReasoningState parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return ReasoningState.of(List.of(), List.of(), "模型返回为空");
        }
        String json = extractJson(raw);
        if (json.isBlank()) {
            return ReasoningState.of(List.of(), List.of(), "模型返回中没有 JSON 对象");
        }
        try {
            JsonNode node = OBJECT_MAPPER.readTree(json);
            List<String> hypotheses = readStringList(node.path("hypotheses"));
            List<ToolTask> tasks = parseTasks(node.path("tasks"));
            String note = text(node, "reasoningNote");
            return ReasoningState.of(hypotheses, tasks, note.isBlank() ? "模型已生成取证计划" : note);
        } catch (Exception e) {
            return ReasoningState.of(List.of(), List.of(), "JSON 解析异常：" + e.getMessage());
        }
    }

    private List<ToolTask> parseTasks(JsonNode tasksNode) {
        List<ToolTask> tasks = new ArrayList<>();
        if (tasksNode != null && tasksNode.isArray()) {
            for (JsonNode taskNode : tasksNode) {
                String targetAgent = text(taskNode, "targetAgent");
                if (targetAgent.isBlank()) continue;
                tasks.add(ToolTask.of(
                        targetAgent,
                        text(taskNode, "taskKind"),
                        text(taskNode, "objective"),
                        readStringList(taskNode.path("queries")),
                        readStringList(taskNode.path("expectedSignals")),
                        readStringList(taskNode.path("hypothesisIds")),
                        readStringList(taskNode.path("evidenceGaps")),
                        readStringList(taskNode.path("acceptanceCriteria"))
                ));
            }
        }
        return tasks;
    }

    private String extractJson(String raw) {
        int start = raw.indexOf('{');
        int end = raw.lastIndexOf('}');
        if (start < 0 || end <= start) return "";
        return raw.substring(start, end + 1);
    }

    private List<String> readStringList(JsonNode node) {
        List<String> values = new ArrayList<>();
        if (node != null && node.isArray()) {
            for (JsonNode value : node) {
                if (value != null && value.isTextual() && !value.asText().isBlank()) {
                    values.add(value.asText());
                }
            }
        }
        return values;
    }

    private String text(JsonNode node, String field) {
        if (node == null) return "";
        return node.path(field).asText("");
    }
}
