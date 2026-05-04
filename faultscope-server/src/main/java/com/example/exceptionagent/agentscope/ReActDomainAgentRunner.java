package com.example.exceptionagent.agentscope;

import com.example.exceptionagent.agent.AgentContext;
import com.example.exceptionagent.agent.AgentOutput;
import com.example.exceptionagent.config.AgentCapabilityConfigService;
import com.example.exceptionagent.llm.LlmClient;
import com.example.exceptionagent.model.EvidenceItem;
import com.example.exceptionagent.tool.CommandResult;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.memory.InMemoryMemory;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.tool.Toolkit;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashSet;
import java.util.Optional;

public class ReActDomainAgentRunner {
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private final LlmClient llmClient;
    private final AgentCapabilityConfigService configService;

    public ReActDomainAgentRunner(LlmClient llmClient) {
        this(llmClient, null);
    }

    public ReActDomainAgentRunner(LlmClient llmClient, AgentCapabilityConfigService configService) {
        this.llmClient = llmClient;
        this.configService = configService;
    }

    public AgentOutput run(String agentName, String evidenceType, String sourceTool, String defaultPrompt,
                           Toolkit toolkit, AgentContext context) {
        return run(agentName, evidenceType, sourceTool, defaultPrompt, toolkit, context, null, null);
    }

    public AgentOutput run(String agentName, String evidenceType, String sourceTool, String defaultPrompt,
                           Toolkit toolkit, AgentContext context, FaultScopeToolkits.CodeTools codeTools) {
        return run(agentName, evidenceType, sourceTool, defaultPrompt, toolkit, context, codeTools, null);
    }

    public AgentOutput run(String agentName, String evidenceType, String sourceTool, String defaultPrompt,
                           Toolkit toolkit, AgentContext context, FaultScopeToolkits.LogTools logTools) {
        return run(agentName, evidenceType, sourceTool, defaultPrompt, toolkit, context, null, logTools);
    }

    private AgentOutput run(String agentName, String evidenceType, String sourceTool, String defaultPrompt,
                            Toolkit toolkit, AgentContext context, FaultScopeToolkits.CodeTools codeTools,
                            FaultScopeToolkits.LogTools logTools) {
        String taskText = toolTaskText(context);
        Map<String, String> config = configService == null ? Map.of() : configService.valuesFor(agentName);
        String sysPrompt = """
                你是 %s，只负责总控下发的单个本领域取证任务。
                你的职责是“证据采集器 + 本域判断器”，不是跨域归因器。
                你可以使用工具反复查询，直到拿到足够事实证据或达到最大工具轮数。
                你只能判断本领域事实是否成立，例如：日志里是否存在异常、代码里是否存在资源关闭、数据库里是否存在锁等待或长事务。
                不要分析完整故障链路，不要给最终根因，不要替其他 Agent 进行跨域推理，不要调用本领域外工具。
                最终只输出本领域事实证据摘要，不要输出原始 JSON、完整日志或完整命令输出。
                输出必须包含：
                - 取证结果：找到/未找到，以及一句话本域判断
                - 关键发现：列出 1 到 5 条事实
                - 未找到项：列出无法确认的事实
                - 建议下一步：只建议总控继续证明或反证的方向，不要给最终根因

                Agent 配置：
                tools=%s
                mcpServers=%s
                skills=%s

                %s
                %s
                """.formatted(agentName,
                config.getOrDefault("tools", "[]"),
                config.getOrDefault("mcpServers", "[]"),
                config.getOrDefault("skills", "[]"),
                defaultPrompt,
                config.getOrDefault("systemPrompt", ""));
        TrackingLlmClient trackingLlmClient = new TrackingLlmClient(llmClient);
        ReActAgent agent = ReActAgent.builder()
                .name(agentName)
                .description(agentName + " ReAct 取证 Agent")
                .sysPrompt(sysPrompt)
                .model(new FaultScopeLlmModel(modelName(agentName), trackingLlmClient))
                .toolkit(toolkit)
                .memory(new InMemoryMemory())
                .maxIters(maxToolSteps(agentName))
                .enableMetaTool(true)
                .enablePendingToolRecovery(true)
                .build();
        Msg response = agent.call(Msg.builder()
                .name("SupervisorAgent")
                .role(MsgRole.USER)
                .content(TextBlock.builder().text(taskText).build())
                .build()).block();
        String summary = response == null ? "" : response.getTextContent();
        if (codeTools != null && codeTools.lastResult() == null) {
            replayModelSelectedCodeToolCall(trackingLlmClient.rawOutputs(), codeTools);
        }
        if (logTools != null && logTools.lastResult() == null) {
            logTools.lokiQuery(observationQueries(context));
        }
        EvidenceItem evidence = evidenceItem(agentName, evidenceType, sourceTool, context, summary, codeTools, logTools);
        return AgentOutput.of(agentName + " ReAct 取证完成：" + objective(context), List.of(evidence), List.of());
    }

    private EvidenceItem evidenceItem(String agentName, String evidenceType, String sourceTool, AgentContext context,
                                      String summary, FaultScopeToolkits.CodeTools codeTools,
                                      FaultScopeToolkits.LogTools logTools) {
        if (codeTools != null && codeTools.lastResult() != null) {
            CommandResult result = codeTools.lastResult();
            String modelConclusion = summary == null || summary.isBlank()
                    ? "CodeAgent 未输出额外结论"
                    : truncate(summary.replace('\r', ' ').replace('\n', ' ').trim(), 700);
            boolean found = result.success() && result.output() != null && !result.output().isBlank()
                    && !result.output().contains("No such file or directory");
            String evidenceSummary = (found ? "真实代码只读命令已返回代码事实" : "真实代码只读命令未命中有效代码")
                    + "；Agent结论：" + truncate(modelConclusion, 220);
            return EvidenceItem.create(context.task().id(), agentName, sourceTool, evidenceType,
                    objective(context),
                    evidenceSummary,
                    result.output(),
                    codeSignals(found),
                    found ? 0.76 : 0.38);
        }
        if (logTools != null && logTools.lastResult() != null) {
            CommandResult result = logTools.lastResult();
            String task = context.toolTask() == null ? "检查本领域状态" : context.toolTask().objective();
            List<String> signals = logSignals(result.output());
            boolean hasEntries = hasLokiEntries(result.output());
            LogEvidence logEvidence = summarizeLokiResult(result.output(), hasEntries);
            return EvidenceItem.create(context.task().id(), agentName, sourceTool, evidenceType,
                    task,
                    logEvidence.summary(),
                    logEvidence.details(),
                    signals,
                    hasEntries ? 0.82 : 0.35);
        }
        EvidenceItem evidence = EvidenceItem.create(context.task().id(), agentName, sourceTool, evidenceType,
                objective(context),
                evidenceSummary(agentName, summary),
                summary,
                List.of("agentscope_react", "real_tool_agent"),
                summary.isBlank() ? 0.25 : 0.72);
        return evidence;
    }

    private void replayModelSelectedCodeToolCall(List<String> rawOutputs, FaultScopeToolkits.CodeTools codeTools) {
        for (String raw : rawOutputs) {
            JsonNode node = toolCallNode(raw);
            if (node == null) {
                continue;
            }
            String tool = node.path("tool").asText(node.path("toolName").asText(""));
            if (!"shell_readonly".equals(tool)) {
                continue;
            }
            JsonNode commandNode = node.path("arguments").path("command");
            if (!commandNode.isArray()) {
                continue;
            }
            List<String> command = new ArrayList<>();
            for (JsonNode item : commandNode) {
                if (item != null && item.isTextual() && !item.asText().isBlank()) {
                    command.add(item.asText());
                }
            }
            if (!command.isEmpty()) {
                codeTools.shellReadonly(command);
                return;
            }
        }
    }

    private JsonNode toolCallNode(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        int start = raw.indexOf('{');
        int end = raw.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return null;
        }
        try {
            JsonNode node = OBJECT_MAPPER.readTree(raw.substring(start, end + 1));
            String tool = node.path("tool").asText(node.path("toolName").asText(""));
            return tool.isBlank() ? null : node;
        } catch (Exception ignored) {
            return null;
        }
    }

    private List<String> mergedSignals(List<String> toolSignals) {
        LinkedHashSet<String> signals = new LinkedHashSet<>();
        signals.add("agentscope_react");
        signals.add("real_tool_agent");
        signals.addAll(toolSignals);
        return signals.stream().toList();
    }

    private List<String> codeSignals(boolean found) {
        LinkedHashSet<String> signals = new LinkedHashSet<>();
        signals.add("agentscope_react");
        signals.add("real_tool_agent");
        signals.add("real_code_shell");
        signals.add(found ? "code_snippet_found" : "code_no_hit");
        return signals.stream().toList();
    }

    private LogEvidence summarizeLokiResult(String output, boolean hasEntries) {
        if (!hasEntries) {
            return new LogEvidence("未找到。Loki 查询没有返回匹配日志。",
                    "未找到匹配日志。\n未找到项：异常日志条目、关联调用栈、traceId。");
        }
        List<String> messages = extractLokiMessages(output);
        String joined = String.join("\n", messages);
        String summary = "找到。Loki 返回 " + Math.max(1, messages.size()) + " 条相关日志。";
        if (joined.contains("DruidDataSource") || joined.contains("abandon connection")) {
            summary += " 命中 DruidDataSource abandon connection 日志。";
        }
        if (joined.contains("OrderService.resetDemoData(OrderService.java:32)")) {
            summary += " 连接借出栈指向 OrderService.resetDemoData(OrderService.java:32)。";
        }
        StringBuilder details = new StringBuilder();
        details.append("找到的关键事实：\n");
        if (joined.contains("DruidDataSource") || joined.contains("abandon connection")) {
            details.append("- 存在 Druid abandon connection 错误日志。\n");
        }
        if (joined.contains("http-nio-8090-exec-1")) {
            details.append("- owner thread 为 http-nio-8090-exec-1。\n");
        }
        if (joined.contains("OrderService.resetDemoData(OrderService.java:32)")) {
            details.append("- 连接借出栈包含 OrderService.resetDemoData(OrderService.java:32)。\n");
        }
        if (joined.contains("DemoProblemController.reset(DemoProblemController.java:25)")) {
            details.append("- 调用链包含 DemoProblemController.reset(DemoProblemController.java:25)。\n");
        }
        if (joined.contains("WAITING")) {
            details.append("- 日志显示 ownerThread current state 为 WAITING。\n");
        }
        details.append("未找到项：\n");
        if (!joined.matches("(?s).*traceId[=:][A-Za-z0-9_.:-]+.*") && !joined.matches("(?s).*\"traceId\":\"(?!none\").+?\".*")) {
            details.append("- 未找到有效 traceId。\n");
        }
        if (!joined.toLowerCase().contains("select ") && !joined.toLowerCase().contains("update ")) {
            details.append("- 未找到 SQL 文本。\n");
        }
        if (!joined.contains("commit") && !joined.contains("rollback")) {
            details.append("- 未找到事务提交或回滚日志。\n");
        }
        return new LogEvidence(summary, details.toString().strip());
    }

    private List<String> extractLokiMessages(String output) {
        if (output == null || output.isBlank()) {
            return List.of();
        }
        List<String> messages = new java.util.ArrayList<>();
        for (String line : output.split("\\R")) {
            String trimmed = line.strip();
            if (!trimmed.startsWith("{")) {
                continue;
            }
            try {
                JsonNode root = OBJECT_MAPPER.readTree(trimmed);
                JsonNode streams = root.path("data").path("result");
                if (!streams.isArray()) {
                    continue;
                }
                for (JsonNode stream : streams) {
                    JsonNode values = stream.path("values");
                    if (!values.isArray()) {
                        continue;
                    }
                    for (JsonNode value : values) {
                        if (value.isArray() && value.size() > 1) {
                            messages.add(value.get(1).asText());
                        }
                    }
                }
            } catch (Exception ignored) {
                // 单条 Loki 响应解析失败不影响其他查询结果摘要。
            }
        }
        return messages.stream().limit(8).toList();
    }

    private List<String> logSignals(String text) {
        String output = text == null ? "" : text.toLowerCase();
        LinkedHashSet<String> signals = new LinkedHashSet<>();
        signals.add("agentscope_react");
        signals.add("real_tool_agent");
        signals.add("real_loki");
        if (hasLokiEntries(text)) {
            signals.add("loki_entries_found");
        } else {
            signals.add("loki_no_hit");
        }
        if (output.contains("abandon connection") || output.contains("druiddatasource")) {
            signals.add("druid_abandoned_connection");
        }
        if (output.contains("outofmemoryerror") || output.contains("java heap space")) {
            signals.add("oom");
        }
        if (output.contains("transaction timed out") || output.contains("lock wait")) {
            signals.add("database_wait_or_timeout");
        }
        return signals.stream().toList();
    }

    private List<String> observationQueries(AgentContext context) {
        LinkedHashSet<String> queries = new LinkedHashSet<>();
        if (context.toolTask() != null) {
            queries.addAll(context.toolTask().queries());
        }
        String input = context.input() == null ? "" : context.input();
        for (String marker : List.of("abandon connection", "open stackTrace", "DruidDataSource", "OrderService.resetDemoData",
                "http-nio-8090-exec-1")) {
            if (input.contains(marker)) {
                queries.add(marker);
            }
        }
        extract(input, "\\[([A-Za-z0-9_.-]+(?:service|app)[A-Za-z0-9_.-]*)]").ifPresent(queries::add);
        extract(input, "([a-zA-Z_$][\\w$]*\\.){2,}[A-Z][\\w$]*(?:\\.[a-zA-Z_$][\\w$]*)?").ifPresent(queries::add);
        if (queries.isEmpty()) {
            queries.add(input.substring(0, Math.min(input.length(), 120)));
        }
        return queries.stream().filter(value -> value != null && !value.isBlank()).limit(8).toList();
    }

    private Optional<String> extract(String input, String regex) {
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile(regex).matcher(input == null ? "" : input);
        return matcher.find() ? Optional.of(matcher.group()) : Optional.empty();
    }

    private record LogEvidence(String summary, String details) {
    }

    private boolean hasLokiEntries(String output) {
        return output != null && output.contains("\"stream\"") && output.contains("\"values\"")
                && !output.contains("\"result\":[]");
    }

    private String toolTaskText(AgentContext context) {
        if (context.toolTask() == null) {
            return """
                    Supervisor 下达任务：检查本领域状态
                    查询点：[]
                    期望信号：[]
                    用户原始输入：
                    %s

                    EvidenceBoard：
                    %s
                    """.formatted(truncate(context.input(), 2500), context.board().summary(context.task().id(), 3000).text());
        }
        return """
                Supervisor 下达任务：
                taskKind=%s
                objective=%s
                evidenceGaps=%s
                acceptanceCriteria=%s

                你必须围绕 evidenceGaps 取证，并在摘要里说明 acceptanceCriteria 是否被具体事实满足。
                工具执行成功只代表完成查询，不代表假设被支持。

                Supervisor 指定的取证对象或查询点：
                %s

                期待验证的信号：
                %s

                用户原始输入：
                %s

                EvidenceBoard：
                %s
                """.formatted(context.toolTask().taskKind(), context.toolTask().objective(),
                context.toolTask().evidenceGaps(), context.toolTask().acceptanceCriteria(),
                context.toolTask().queries(), context.toolTask().expectedSignals(), truncate(context.input(), 2500),
                context.board().summary(context.task().id(), 3000).text());
    }

    private String objective(AgentContext context) {
        return context.toolTask() == null ? "检查本领域状态" : context.toolTask().objective();
    }

    private String evidenceSummary(String agentName, String summary) {
        if (summary == null || summary.isBlank()) {
            return agentName + " 未返回取证摘要";
        }
        String normalized = summary.replace('\r', ' ').replace('\n', ' ').trim();
        String[] preferredMarkers = {"最高命中", "rootCause", "root cause", "可信信号", "命中了什么"};
        for (String marker : preferredMarkers) {
            int index = normalized.indexOf(marker);
            if (index >= 0) {
                String tail = normalized.substring(index).replace("**", "").trim();
                return agentName + " 取证摘要：" + truncate(tail, 180);
            }
        }
        return agentName + " 取证摘要：" + truncate(normalized, 180);
    }

    private String truncate(String value, int maxLength) {
        return value.length() <= maxLength ? value : value.substring(0, maxLength) + "...";
    }

    private int maxToolSteps(String agentName) {
        int fallback = 4;
        int configured = configService == null ? fallback : configService.intValue(agentName, "maxToolSteps", fallback);
        return Math.max(1, Math.min(configured, 12));
    }

    private String modelName(String agentName) {
        if (configService == null) {
            return "faultscope-llm";
        }
        return configService.value("Model", "model", "faultscope-llm");
    }

    private static final class TrackingLlmClient implements LlmClient {
        private final LlmClient delegate;
        private final List<String> rawOutputs = new ArrayList<>();

        private TrackingLlmClient(LlmClient delegate) {
            this.delegate = delegate;
        }

        @Override
        public String complete(String systemPrompt, String userPrompt) {
            String raw = delegate.complete(systemPrompt, userPrompt);
            rawOutputs.add(raw);
            return raw;
        }

        private List<String> rawOutputs() {
            return rawOutputs;
        }
    }
}
