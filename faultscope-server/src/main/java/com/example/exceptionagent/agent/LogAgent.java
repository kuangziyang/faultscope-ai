package com.example.exceptionagent.agent;

import com.example.exceptionagent.model.EvidenceItem;
import com.example.exceptionagent.agentscope.FaultScopeToolkits;
import com.example.exceptionagent.agentscope.ReActDomainAgentRunner;
import com.example.exceptionagent.tool.CommandResult;
import com.example.exceptionagent.tool.LokiQueryTool;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class LogAgent implements DiagnosisAgent {
    private static final Logger log = LoggerFactory.getLogger(LogAgent.class);
    private final LokiQueryTool lokiQueryTool;
    private final ReActDomainAgentRunner reActRunner;

    public LogAgent(LokiQueryTool lokiQueryTool) {
        this(lokiQueryTool, null);
    }

    public LogAgent(LokiQueryTool lokiQueryTool, ReActDomainAgentRunner reActRunner) {
        this.lokiQueryTool = lokiQueryTool;
        this.reActRunner = reActRunner;
    }

    @Override
    public String name() {
        return "LogAgent";
    }

    @Override
    public AgentOutput run(AgentContext context) {
        // LogAgent 只负责从 Loki 取证并给出摘要，最终根因仍交给 SupervisorAgent。
        log.info("日志取证开始：taskId={} objective={}", context.task().id(), objective(context));
        if (reActRunner != null) {
            FaultScopeToolkits.LogToolkitHandle logToolkit = FaultScopeToolkits.logHandle(lokiQueryTool, toolTaskText(context));
            return reActRunner.run(name(), "log", "agentscope-loki-tool", """
                    可用工具 loki_query 会查询真实 Loki。
                    你必须至少调用一次 loki_query，不能只根据上下文直接生成取证摘要。
                    你的任务只有一个：证明日志里是否存在能支撑当前假设的事实。
                    你需要自己决定短关键词、logger、selector、traceId、时间窗口相关词的组合。
                    你不能判断哪段代码未关闭，也不能输出跨域根因。
                    最终只输出取证摘要：找到/未找到、本域立场、检索过程、关键日志事实、未找到项。
                    不要输出“评判标准满足情况”或“建议下一步”，下一步由 Supervisor 自行判断。
                    不要复述 Loki 原始 JSON 或完整日志。
                    """, logToolkit.toolkit(), context, logToolkit.tools());
        }
        CommandResult result = lokiQueryTool.query(toolTaskText(context),
                context.toolTask() == null ? List.of() : context.toolTask().queries());
        List<String> signals = detectSignals(result.output());
        log.info("日志取证完成：taskId={} success={} signalCount={} outputLength={}",
                context.task().id(), result.success(), signals.size(), result.output() == null ? 0 : result.output().length());
        if (result.success() && hasLokiEntries(result.output()) && !signals.isEmpty()) {
            EvidenceItem evidence = EvidenceItem.create(context.task().id(), name(), "loki-http-query", "log",
                    "NEUTRAL",
                    List.of(), List.of(),
                    objective(context),
                    "真实 Loki 查询命中业务异常日志，任务：" + objective(context), trim(result.output(), 3000),
                    signals, 0.86);
            return AgentOutput.of("真实 Loki 日志取证完成：" + objective(context), List.of(evidence), List.of());
        }
        EvidenceItem evidence = EvidenceItem.create(context.task().id(), name(), "logcli", "log",
                "INSUFFICIENT",
                List.of(), List.of(),
                objective(context),
                "真实 Loki 查询未命中或失败，任务：" + objective(context), trim(result.output(), 3000),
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
        if (lower.contains("abandon connection") || lower.contains("removeabandoned") || lower.contains("druiddatasource")) {
            signals.add("druid_abandoned_connection");
        }
        if (lower.contains("traceid")) {
            signals.add("trace_id");
        }
        return signals.size() == 1 ? List.of() : signals;
    }

    private String objective(AgentContext context) {
        return context.toolTask() == null ? "查询异常日志" : context.toolTask().objective();
    }

    private String toolTaskText(AgentContext context) {
        if (context.toolTask() == null) {
            return "";
        }
        return """
                objective=%s
                taskKind=%s
                queries=%s
                expectedSignals=%s
                evidenceGaps=%s
                acceptanceCriteria=%s
                """.formatted(context.toolTask().objective(), context.toolTask().taskKind(),
                context.toolTask().queries(), context.toolTask().expectedSignals(),
                context.toolTask().evidenceGaps(), context.toolTask().acceptanceCriteria());
    }

    private String trim(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() > max ? value.substring(0, max) + "..." : value;
    }

    private boolean hasLokiEntries(String output) {
        return output != null && output.contains("\"stream\"") && output.contains("\"values\"")
                && !output.contains("\"result\":[]");
    }
}
