package com.example.exceptionagent.agent;

import com.example.exceptionagent.model.EvidenceItem;
import com.example.exceptionagent.tool.CommandResult;
import com.example.exceptionagent.tool.DemoToolGateway;
import com.example.exceptionagent.tool.LokiQueryTool;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class LogAgent implements DiagnosisAgent {
    private final DemoToolGateway tools;
    private final LokiQueryTool lokiQueryTool;

    public LogAgent(DemoToolGateway tools, LokiQueryTool lokiQueryTool) {
        this.tools = tools;
        this.lokiQueryTool = lokiQueryTool;
    }

    @Override
    public String name() {
        return "LogAgent";
    }

    @Override
    public AgentOutput run(AgentContext context) {
        // LogAgent 只负责从 Loki 取证并给出摘要，最终根因仍交给 SupervisorAgent。
        CommandResult result = lokiQueryTool.query(context.input());
        List<String> signals = detectSignals(context.input() + "\n" + result.output());
        if (result.success() && !signals.isEmpty()) {
            EvidenceItem evidence = EvidenceItem.create(context.task().id(), name(), "loki-http-query", "log",
                    "真实 Loki 查询命中业务异常日志，任务：" + objective(context), trim(result.output(), 3000),
                    signals, 0.86);
            return AgentOutput.of("真实 Loki 日志取证完成：" + objective(context), List.of(evidence), List.of());
        }
        EvidenceItem evidence = EvidenceItem.create(context.task().id(), name(), "logcli", "log",
                "真实 Loki 查询未命中或失败，任务：" + objective(context), trim(result.output() + "\n" + tools.logs(context.input()), 3000),
                List.of("loki_query_failed"), 0.35);
        return AgentOutput.of("Loki 真实取证失败或无结果：" + objective(context), List.of(evidence), List.of());
    }

    private List<String> detectSignals(String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        List<String> signals = new ArrayList<>();
        signals.add("real_loki");
        if (lower.contains("outofmemoryerror") || lower.contains("java heap space")) {
            signals.add("oom");
        }
        if (lower.contains("transaction timed out") || lower.contains("事务超时")) {
            signals.add("transaction_timeout");
        }
        if (lower.contains("lock wait") || lower.contains("lock_wait")) {
            signals.add("lock_wait");
        }
        if (lower.contains("traceid")) {
            signals.add("trace_id");
        }
        return signals.size() == 1 ? List.of() : signals;
    }

    private String objective(AgentContext context) {
        return context.toolTask() == null ? "查询异常日志" : context.toolTask().objective();
    }

    private String trim(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() > max ? value.substring(0, max) + "..." : value;
    }
}
