package com.example.exceptionagent.agent;

import com.example.exceptionagent.model.EvidenceItem;

import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class InputAgent implements DiagnosisAgent {
    @Override
    public String name() {
        return "InputAgent";
    }

    @Override
    public AgentOutput run(AgentContext context) {
        String input = context.input();
        String lower = input.toLowerCase(Locale.ROOT);
        String type = lower.contains("outofmemoryerror") ? "oom"
                : lower.contains("abandon connection") || lower.contains("removeabandoned") ? "connection_pool_abandoned"
                : lower.contains("transaction") || input.contains("事务") ? "transaction_timeout"
                : "java_exception";
        String traceId = extract(input, Pattern.compile("traceId=([A-Za-z0-9_.:-]+)")).orElse("未识别");
        String service = extract(input, Pattern.compile("\\b([A-Za-z0-9-]+-service)\\b")).orElse("未识别");
        String summary = "识别异常类型为 " + type + "，提取 traceId=" + traceId + "，疑似服务 " + service + "。";
        String excerpt = input.length() > 500 ? input.substring(0, 500) + "..." : input;
        EvidenceItem evidence = EvidenceItem.create(context.task().id(), name(), "parser", "input",
                "NEUTRAL", List.<String>of(), List.<String>of(),
                "解析输入异常",
                summary,
                excerpt,
                List.of(type, "traceId"), 0.92);
        return AgentOutput.of("输入解析完成", List.of(evidence), List.of());
    }

    private java.util.Optional<String> extract(String input, Pattern pattern) {
        Matcher matcher = pattern.matcher(input);
        if (matcher.find()) {
            return java.util.Optional.of(matcher.group(1));
        }
        return java.util.Optional.empty();
    }
}
