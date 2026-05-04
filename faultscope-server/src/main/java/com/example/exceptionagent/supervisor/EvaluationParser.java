package com.example.exceptionagent.supervisor;

import com.example.exceptionagent.model.HypothesisEvaluation;
import com.example.exceptionagent.model.ToolTask;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;

public class EvaluationParser {
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    public HypothesisEvaluation parse(String raw, String fallbackHypothesisId) {
        if (raw == null || raw.isBlank()) {
            return HypothesisEvaluation.of(fallbackHypothesisId, "INSUFFICIENT", 0.0, false,
                    List.of(), "模型返回为空");
        }
        String json = extractJson(raw);
        if (json.isBlank()) {
            return HypothesisEvaluation.of(fallbackHypothesisId, "INSUFFICIENT", 0.0, false,
                    List.of(), "模型返回中没有 JSON 对象");
        }
        try {
            JsonNode node = OBJECT_MAPPER.readTree(json);
            List<ToolTask> tasks = parseTasks(node.path("nextTasks"), fallbackHypothesisId);
            String hypothesisId = text(node, "hypothesisId");
            if (hypothesisId.isBlank()) hypothesisId = fallbackHypothesisId;
            String status = text(node, "status");
            double confidence = clamp(node.path("confidence").asDouble(0.0));
            boolean stopReasoning = node.path("stopReasoning").asBoolean(false);
            String reasoningNote = text(node, "reasoningNote");
            if (status.isBlank()) status = "INSUFFICIENT";
            return HypothesisEvaluation.of(hypothesisId, status, confidence, stopReasoning, tasks,
                    reasoningNote.isBlank() ? "总控已完成当前假设评估。" : reasoningNote);
        } catch (Exception e) {
            return HypothesisEvaluation.of(fallbackHypothesisId, "INSUFFICIENT", 0.0, false,
                    List.of(), "JSON 解析异常：" + e.getMessage());
        }
    }

    private List<ToolTask> parseTasks(JsonNode tasksNode, String hypothesisId) {
        List<ToolTask> tasks = new ArrayList<>();
        if (tasksNode != null && tasksNode.isArray()) {
            for (JsonNode taskNode : tasksNode) {
                String targetAgent = text(taskNode, "targetAgent");
                if (targetAgent.isBlank()) continue;
                List<String> ids = readStringList(taskNode.path("hypothesisIds"));
                if (ids.isEmpty()) ids = List.of(hypothesisId);
                tasks.add(ToolTask.of(
                        targetAgent,
                        text(taskNode, "taskKind"),
                        text(taskNode, "objective"),
                        readStringList(taskNode.path("queries")),
                        readStringList(taskNode.path("expectedSignals")),
                        ids,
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

    private double clamp(double value) {
        return Math.max(0.0, Math.min(1.0, value));
    }
}
