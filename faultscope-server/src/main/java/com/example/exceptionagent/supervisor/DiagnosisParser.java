package com.example.exceptionagent.supervisor;

import com.example.exceptionagent.model.EvidenceItem;
import com.example.exceptionagent.model.FinalDiagnosis;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;

public class DiagnosisParser {
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    public FinalDiagnosis parse(String raw, List<EvidenceItem> evidence) {
        if (raw == null || raw.isBlank()) {
            return fallback("模型返回为空", evidence, raw);
        }
        String json = extractJson(raw);
        if (json.isBlank()) {
            return fallback("模型返回中没有 JSON 对象", evidence, raw);
        }
        try {
            JsonNode node = OBJECT_MAPPER.readTree(json);
            String rootCause = text(node, "rootCause", "root_cause");
            if (rootCause.isBlank()) {
                return fallback("JSON 缺少 rootCause/root_cause 字段", evidence, raw);
            }
            double confidence = clamp(node.path("confidence").asDouble(0.0));
            List<String> repairSuggestions = readStringList(node, "repairSuggestions", "repair_suggestions", "fixDirection", "fix_direction");
            String reasoningNote = text(node, "reasoningNote", "reasoning_note", "analysis", "summary");
            return FinalDiagnosis.of(
                    rootCause,
                    confidence,
                    evidence.stream().map(item -> item.sourceAgent() + "：" + item.summary()).toList(),
                    repairSuggestions,
                    reasoningNote.isBlank() ? raw : reasoningNote
            );
        } catch (Exception e) {
            return fallback("JSON 解析异常：" + e.getMessage(), evidence, raw);
        }
    }

    private String extractJson(String raw) {
        int start = raw.indexOf('{');
        int end = raw.lastIndexOf('}');
        if (start < 0 || end <= start) return "";
        return raw.substring(start, end + 1);
    }

    private List<String> readStringList(JsonNode node, String... fields) {
        for (String field : fields) {
            List<String> values = readStringList(node == null ? null : node.path(field));
            if (!values.isEmpty()) {
                return values;
            }
        }
        return List.of();
    }

    private List<String> readStringList(JsonNode node) {
        List<String> values = new ArrayList<>();
        if (node != null && node.isArray()) {
            for (JsonNode value : node) {
                if (value != null && value.isTextual() && !value.asText().isBlank()) {
                    values.add(value.asText());
                }
            }
        } else if (node != null && node.isTextual() && !node.asText().isBlank()) {
            values.add(node.asText());
        }
        return values;
    }

    private String text(JsonNode node, String... fields) {
        if (node == null) return "";
        for (String field : fields) {
            String value = node.path(field).asText("");
            if (!value.isBlank()) {
                return value;
            }
        }
        return "";
    }

    private double clamp(double value) {
        return Math.max(0.0, Math.min(1.0, value));
    }

    private FinalDiagnosis fallback(String reason, List<EvidenceItem> evidence, String raw) {
        return FinalDiagnosis.of(
                "模型未返回可解析最终归因",
                0.30,
                evidence.stream().map(item -> item.sourceAgent() + "：" + item.summary()).toList(),
                List.of("补充完整异常信息"),
                raw != null && raw.length() > 220 ? raw.substring(0, 220) + "..." : raw
        );
    }
}
