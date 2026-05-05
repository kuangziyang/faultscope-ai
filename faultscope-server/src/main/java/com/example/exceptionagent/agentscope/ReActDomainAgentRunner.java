package com.example.exceptionagent.agentscope;

import com.example.exceptionagent.agent.AgentContext;
import com.example.exceptionagent.agent.AgentOutput;
import com.example.exceptionagent.config.AgentCapabilityConfigService;
import com.example.exceptionagent.config.PromptTemplateService;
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

public class ReActDomainAgentRunner {
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private final LlmClient llmClient;
    private final AgentCapabilityConfigService configService;
    private final PromptTemplateService promptTemplateService;

    public ReActDomainAgentRunner(LlmClient llmClient) {
        this(llmClient, null);
    }

    public ReActDomainAgentRunner(LlmClient llmClient, AgentCapabilityConfigService configService) {
        this(llmClient, configService, null);
    }

    public ReActDomainAgentRunner(LlmClient llmClient, AgentCapabilityConfigService configService,
                                  PromptTemplateService promptTemplateService) {
        this.llmClient = llmClient;
        this.configService = configService;
        this.promptTemplateService = promptTemplateService;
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
        String sysPrompt = systemPrompt(agentName, defaultPrompt, config);
        TrackingLlmClient trackingLlmClient = new TrackingLlmClient(llmClient);
        ReActAgent agent = ReActAgent.builder()
                .name(agentName)
                .description(agentName + " ReAct 取证 Agent")
                .sysPrompt(sysPrompt)
                .model(new FaultScopeLlmModel(modelName(agentName), trackingLlmClient,
                        agentName, "LLM_TOOL_AGENT", agentName + " 子 Agent 模型调用"))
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
        boolean replayedCodeTool = false;
        int processedRawOutputs = trackingLlmClient.rawOutputs().size();
        if (codeTools != null && codeTools.lastResult() == null) {
            replayedCodeTool = replayModelSelectedCodeToolCall(trackingLlmClient.rawOutputs(), 0, codeTools);
            processedRawOutputs = trackingLlmClient.rawOutputs().size();
        }
        if (codeTools != null && codeTools.lastResult() == null) {
            Msg retryResponse = agent.call(Msg.builder()
                    .name("SupervisorAgent")
                    .role(MsgRole.USER)
                    .content(TextBlock.builder().text("""
                            上一次响应没有实际调用代码工具，因此不能作为代码取证结论。
                            请回到 Supervisor 下达的 objective、queries、evidenceGaps 和 acceptanceCriteria，
                            自主判断为了证明或反驳该代码事实，下一步需要获取哪类代码上下文。
                            如果需要继续检索或查看代码，请从当前可用代码工具中自行选择一个工具并只输出工具调用 JSON。
                            不要输出自然语言摘要，也不要把“应该由总控再次调用你”作为下一步。
                            """).build())
                    .build()).block();
            String retrySummary = retryResponse == null ? "" : retryResponse.getTextContent();
            if (retrySummary != null && !retrySummary.isBlank()) {
                summary = retrySummary;
            }
            replayedCodeTool = replayModelSelectedCodeToolCall(trackingLlmClient.rawOutputs(), processedRawOutputs, codeTools) || replayedCodeTool;
            processedRawOutputs = trackingLlmClient.rawOutputs().size();
        }
        if (codeTools != null && codeTools.lastResult() != null
                && (replayedCodeTool || lacksCodeAgentJudgement(summary)
                || insufficientCodeConclusionNeedsReview(summary, codeTools))) {
            CodeFollowUpResult followUp = continueCodeInvestigation(agent, trackingLlmClient, codeTools, processedRawOutputs);
            processedRawOutputs = followUp.processedRawOutputs();
            if (!followUp.summary().isBlank()) {
                summary = followUp.summary();
            }
        }
        if (logTools != null && logTools.lastResult() == null) {
            logTools.lokiQuery(observationQueries(context));
        }
        EvidenceItem evidence = evidenceItem(agentName, evidenceType, sourceTool, context, summary, codeTools, logTools);
        if (isKnowledgeAgent(agentName)) {
            return AgentOutput.of(agentName + " LLM Wiki 经验检索完成：" + objective(context), List.of(evidence), List.of());
        }
        return AgentOutput.of(evidence.summary(), List.of(evidence), List.of());
    }

    private String systemPrompt(String agentName, String defaultPrompt, Map<String, String> config) {
        if (isKnowledgeAgent(agentName)) {
            return """
                    你是 KnowledgeAgent，只负责生成假设前的知识经验检索。
                    你的职责是“知识卡片检索器 + 经验提炼器”，不是事实取证 Agent，也不是最终归因器。
                    你只能根据 Supervisor 下发的现象、组件、异常短语、服务名、线程名、栈帧或 InputAgent 信号，检索 LLM Wiki、故障手册和历史案例。
                    最终只输出给 Supervisor 生成 H1/H2/H3 使用的经验摘要，不要输出完整知识卡片原文、原始工具 JSON、最终根因或跨域结论。
                    输出必须包含：
                    - 命中卡片：列出标题或标签；未命中则说明查询词
                    - 常见候选原因：列出 2 到 5 个可验证根因方向
                    - 判断依据：说明这些原因通常对应哪些现象或机制
                    - 需要补齐的信息：列出生成假设前还缺什么事实
                    - 排查经验：给总控参考的验证方向和反模式

                    Agent 配置：
                    tools=%s
                    mcpServers=%s
                    skills=%s

                    %s
                    %s
                    """.formatted(
                    config.getOrDefault("tools", "[]"),
                    config.getOrDefault("mcpServers", "[]"),
                    config.getOrDefault("skills", "[]"),
                    prompt(agentName + ".system", "", defaultPrompt),
                    config.getOrDefault("systemPrompt", ""));
        }
        return prompt("domain.common.system", "prompts/domain-agents/common-system.txt", """
                你是 %s，只负责总控下发的单个本领域取证任务。
                你的职责是“证据采集器 + 本域判断器”，不是跨域归因器。
                你可以使用工具反复查询，直到拿到足够事实证据或达到最大工具轮数。
                你只能判断本领域事实是否成立，例如：日志里是否存在异常、代码里是否存在资源关闭、数据库里是否存在锁等待或长事务。
                不要分析完整故障链路，不要给最终根因，不要替其他 Agent 进行跨域推理，不要调用本领域外工具。
                最终只输出本领域事实证据摘要，不要输出原始 JSON、完整日志或完整命令输出。
                输出必须包含：
                - 取证结果：找到/未找到，以及一句话本域判断
                - 本域立场：SUPPORTS / REFUTES / INSUFFICIENT / NEUTRAL（只能选一个）
                - 检索过程：一句话说明使用了什么工具和命中了哪里
                - 关键发现：列出 1 到 5 条事实
                - 未找到项：列出无法确认的事实
                不要输出“评判标准满足情况”或“建议下一步”，下一步由 Supervisor 自行判断。

                Agent 配置：
                tools=%s
                mcpServers=%s
                skills=%s

                %s
                %s
                """).formatted(agentName,
                config.getOrDefault("tools", "[]"),
                config.getOrDefault("mcpServers", "[]"),
                config.getOrDefault("skills", "[]"),
                prompt(agentName + ".system", "", defaultPrompt),
                config.getOrDefault("systemPrompt", ""));
    }

    private EvidenceItem evidenceItem(String agentName, String evidenceType, String sourceTool, AgentContext context,
                                      String summary, FaultScopeToolkits.CodeTools codeTools,
                                      FaultScopeToolkits.LogTools logTools) {
        if (codeTools != null && codeTools.lastResult() != null) {
            CommandResult result = codeTools.lastResult();
            boolean found = result.success() && result.output() != null && !result.output().isBlank()
                    && !result.output().contains("No such file or directory");
            String stance = codeStance(summary, found);
            String evidenceSummary = codeEvidenceSummary(summary, result.output(), found);
            String excerpt = codeTools.historyText().isBlank()
                    ? "工具调用：" + codeTools.lastToolCall() + "\n工具输出：\n" + result.output()
                    : codeTools.historyText();
            return EvidenceItem.create(context.task().id(), agentName, sourceTool, evidenceType,
                    stance,
                    context.toolTask() == null ? List.of() : context.toolTask().evidenceGaps(),
                    context.toolTask() == null ? List.of() : context.toolTask().acceptanceCriteria(),
                    objective(context),
                    evidenceSummary,
                    excerpt,
                    codeSignals(found),
                    codeConfidence(stance, found));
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
        if (codeTools != null) {
            return EvidenceItem.create(context.task().id(), agentName, sourceTool, evidenceType,
                    "INSUFFICIENT",
                    context.toolTask() == null ? List.of() : context.toolTask().evidenceGaps(),
                    context.toolTask() == null ? List.of() : context.toolTask().acceptanceCriteria(),
                    objective(context),
                    "CodeAgent 未实际调用 shell_readonly，不能给出找到/未找到结论。",
                    summary == null ? "" : summary,
                    List.of("agentscope_react", "real_tool_agent", "code_tool_not_called"),
                    0.20);
        }
        if (isKnowledgeAgent(agentName)) {
            String normalized = summary == null ? "" : summary.replace('\r', ' ').trim();
            boolean hasSummary = !normalized.isBlank();
            return EvidenceItem.create(context.task().id(), agentName, sourceTool, evidenceType,
                    "NEUTRAL",
                    context.toolTask() == null ? List.of() : context.toolTask().evidenceGaps(),
                    context.toolTask() == null ? List.of() : context.toolTask().acceptanceCriteria(),
                    objective(context),
                    hasSummary ? "KnowledgeAgent 知识经验摘要：" + truncate(normalized.replace('\n', ' '), 260)
                            : "KnowledgeAgent 未返回知识经验摘要",
                    hasSummary ? normalized : "未获得可供总控生成假设参考的知识卡片或经验摘要。",
                    hasSummary
                            ? List.of("pre_plan_knowledge", "knowledge_reference", "agentscope_react")
                            : List.of("pre_plan_knowledge", "knowledge_query_no_summary", "agentscope_react"),
                    hasSummary ? 0.68 : 0.25);
        }
        EvidenceItem evidence = EvidenceItem.create(context.task().id(), agentName, sourceTool, evidenceType,
                objective(context),
                evidenceSummary(agentName, summary),
                summary,
                List.of("agentscope_react", "real_tool_agent"),
                summary.isBlank() ? 0.25 : 0.72);
        return evidence;
    }

    private CodeFollowUpResult continueCodeInvestigation(ReActAgent agent, TrackingLlmClient trackingLlmClient,
                                                         FaultScopeToolkits.CodeTools codeTools,
                                                         int processedRawOutputs) {
        String summary = "";
        int processed = processedRawOutputs;
        for (int step = 0; step < 4; step++) {
            Msg finalResponse = agent.call(Msg.builder()
                    .name("SupervisorAgent")
                    .role(MsgRole.USER)
                    .content(TextBlock.builder().text("""
                            代码工具已经返回以下真实结果。
                            请判断当前信息是否足以完成 Supervisor 的 objective / evidenceGaps / acceptanceCriteria。
                            - 如果足够：输出最终取证回复，不要输出工具调用 JSON。必须包含：取证结果、本域立场、检索过程、关键发现、未找到项。
                              不要输出“评判标准满足情况”或“建议下一步”，下一步由 Supervisor 自行判断。
                            - 如果不足：不要结束，不要建议总控再调用你；请根据仍缺失的代码事实，自主选择当前可用代码工具继续获取上下文，并只输出工具调用 JSON。

                            已执行工具历史：
                            %s
                            """.formatted(truncate(codeTools.historyText(), 8000))).build())
                    .build()).block();
            String text = finalResponse == null ? "" : finalResponse.getTextContent();
            boolean replayed = replayModelSelectedCodeToolCall(trackingLlmClient.rawOutputs(), processed, codeTools);
            processed = trackingLlmClient.rawOutputs().size();
            if (replayed || toolCallNode(text) != null) {
                continue;
            }
            if (text != null && !text.isBlank()) {
                summary = text;
                break;
            }
        }
        return new CodeFollowUpResult(summary, processed);
    }

    private boolean insufficientCodeConclusionNeedsReview(String summary, FaultScopeToolkits.CodeTools codeTools) {
        String normalized = summary == null ? "" : summary.toUpperCase();
        if (!normalized.contains("INSUFFICIENT")) {
            return false;
        }
        String history = codeTools == null ? "" : codeTools.historyText();
        if (history == null || history.isBlank()) {
            return false;
        }
        boolean hasSourceLocation = java.util.regex.Pattern
                .compile("(?m)^[^\\n:]+\\.(?:java|kt|xml|ya?ml|properties):\\d+:")
                .matcher(history)
                .find();
        if (!hasSourceLocation) {
            return false;
        }
        boolean claimsMissingContext = normalized.contains("方法体内容缺失")
                || normalized.contains("源码")
                || normalized.contains("上下文不足")
                || normalized.contains("无法确认")
                || normalized.contains("未成功定位");
        return claimsMissingContext;
    }

    private boolean replayModelSelectedCodeToolCall(List<String> rawOutputs, int fromIndex,
                                                    FaultScopeToolkits.CodeTools codeTools) {
        for (int i = Math.max(0, fromIndex); i < rawOutputs.size(); i++) {
            String raw = rawOutputs.get(i);
            JsonNode node = toolCallNode(raw);
            if (node == null) {
                continue;
            }
            String tool = node.path("tool").asText(node.path("toolName").asText(""));
            JsonNode arguments = node.path("arguments");
            if ("shell_readonly".equals(tool)) {
                JsonNode commandNode = arguments.path("command");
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
                    return true;
                }
            }
            if ("code_search".equals(tool)) {
                String query = arguments.path("query").asText("");
                if (query.isBlank()) {
                    query = arguments.path("keyword").asText("");
                }
                if (!query.isBlank()) {
                    String filePattern = arguments.path("file_pattern").asText(arguments.path("file").asText(""));
                    if (!filePattern.isBlank() && !query.contains(filePattern)) {
                        query = filePattern + " " + query;
                    }
                    codeTools.codeSearch(query);
                    return true;
                }
            }
            if ("read_file".equals(tool)) {
                String path = arguments.path("path").asText(arguments.path("file").asText(""));
                int line = arguments.path("line").asInt(0);
                if (!path.isBlank()) {
                    codeTools.readFile(path, line);
                    return true;
                }
            }
        }
        return false;
    }

    private record CodeFollowUpResult(String summary, int processedRawOutputs) {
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
        signals.add("real_code_tool");
        signals.add("real_code_shell");
        signals.add(found ? "code_snippet_found" : "code_no_hit");
        return signals.stream().toList();
    }

    private String codeStance(String summary, boolean found) {
        if (!found) {
            return "INSUFFICIENT";
        }
        String text = summary == null ? "" : summary.toUpperCase();
        java.util.regex.Matcher matcher = java.util.regex.Pattern
                .compile("(?:本域立场|本域结论|STANCE|结论)\\s*[:：]\\s*(SUPPORTS|REFUTES|INSUFFICIENT|NEUTRAL)")
                .matcher(text);
        if (matcher.find()) {
            return matcher.group(1);
        }
        if (text.contains("SUPPORTS")) {
            return "SUPPORTS";
        }
        if (text.contains("REFUTES")) {
            return "REFUTES";
        }
        if (text.contains("INSUFFICIENT")) {
            return "INSUFFICIENT";
        }
        if (text.contains("NEUTRAL")) {
            return "NEUTRAL";
        }
        // 工具命中只说明完成了代码检索，不说明假设被支持；没有 CodeAgent 明确本域判断时保持中性。
        return "NEUTRAL";
    }

    private boolean lacksCodeAgentJudgement(String summary) {
        if (summary == null || summary.isBlank()) {
            return true;
        }
        String normalized = summary.toUpperCase();
        return !(normalized.contains("本域立场") || normalized.contains("STANCE")
                || normalized.contains("评判标准") || normalized.contains("关键发现"));
    }

    private String codeEvidenceSummary(String summary, String output, boolean found) {
        String modelConclusion = summary == null ? "" : summary.replace('\r', ' ').trim();
        if (!modelConclusion.isBlank()) {
            return modelConclusion;
        }
        if (!found) {
            return "取证结果：未找到。代码工具没有返回能满足本轮任务的代码片段。";
        }
        String firstFinding = firstCodeFinding(output);
        return "取证结果：找到。代码工具返回了相关代码片段，但 CodeAgent 未输出本域立场和代码行为判断，不能据此支持或反驳假设"
                + (firstFinding.isBlank() ? "" : "：" + firstFinding)
                + "。";
    }

    private String firstCodeFinding(String output) {
        if (output == null || output.isBlank()) {
            return "";
        }
        for (String line : output.split("\\R")) {
            String trimmed = line.strip();
            if (!trimmed.isBlank()) {
                return truncate(trimmed, 180);
            }
        }
        return "";
    }

    private double codeConfidence(String stance, boolean found) {
        if (!found) {
            return 0.35;
        }
        return switch (stance) {
            case "SUPPORTS", "REFUTES" -> 0.82;
            case "INSUFFICIENT" -> 0.45;
            default -> 0.55;
        };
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
            queries.add(context.toolTask().objective());
            queries.addAll(context.toolTask().expectedSignals());
        }
        if (queries.isEmpty()) {
            queries.add(objective(context));
        }
        return queries.stream().filter(value -> value != null && !value.isBlank()).limit(8).toList();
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
                    说明：本轮没有绑定具体 ToolTask，请只基于 Supervisor 下达任务和本 Agent 可用工具做本领域状态检查。
                    """;
        }
        if (isKnowledgeAgent(context.toolTask().targetAgent())) {
            return """
                    Supervisor 下达的知识检索任务：
                    taskKind=%s
                    objective=%s
                    evidenceGaps=%s
                    acceptanceCriteria=%s

                    你必须围绕 objective 和 queries 检索 LLM Wiki / 知识卡片，并把结果提炼为总控生成假设用的经验摘要。
                    知识库命中只代表经验参考，不支持也不反驳任何 H。

                    Supervisor 指定的现象、信号或查询点：
                    %s

                    期待返回的经验信号：
                    %s

                    注意：
                    - 你只做知识经验检索和提炼，不做事实取证，不判断最终根因。
                    - 如果未命中知识卡片，请说明使用了哪些查询词，以及不能从知识库给出候选原因。
                    """.formatted(context.toolTask().taskKind(), context.toolTask().objective(),
                    context.toolTask().evidenceGaps(), context.toolTask().acceptanceCriteria(),
                    context.toolTask().queries(), context.toolTask().expectedSignals());
        }
        return """
                Supervisor 下达任务：
                taskKind=%s
                objective=%s
                evidenceGaps=%s
                acceptanceCriteria=%s

                你必须围绕 evidenceGaps 取证，并根据 acceptanceCriteria 判断本域立场，但不要逐条复述评判标准。
                工具执行成功只代表完成查询，不代表假设被支持。

                Supervisor 指定的取证对象或查询点：
                %s

                期待验证的信号：
                %s

                注意：
                - 你只会收到 Supervisor 提炼后的任务包；本轮需要取证的对象已经写在 objective、queries、expectedSignals、evidenceGaps 和 acceptanceCriteria 中。
                - 如果这些信息不足以完成本领域取证，请只在"未找到项"中说明缺少哪些具体对象或条件。
                - 不要输出“评判标准满足情况”或“建议下一步”，下一步由 Supervisor 自行判断。
                """.formatted(context.toolTask().taskKind(), context.toolTask().objective(),
                context.toolTask().evidenceGaps(), context.toolTask().acceptanceCriteria(),
                context.toolTask().queries(), context.toolTask().expectedSignals());
    }

    private String objective(AgentContext context) {
        return context.toolTask() == null ? "检查本领域状态" : context.toolTask().objective();
    }

    private boolean isKnowledgeAgent(String agentName) {
        return "KnowledgeAgent".equals(agentName);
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
        int fallback = "KnowledgeAgent".equals(agentName) ? 2 : 4;
        int configured = configService == null ? fallback : configService.intValue(agentName, "maxToolSteps", fallback);
        if ("KnowledgeAgent".equals(agentName)) {
            return Math.max(1, Math.min(configured, 2));
        }
        return Math.max(1, Math.min(configured, 12));
    }

    private String modelName(String agentName) {
        if (configService == null) {
            return "faultscope-llm";
        }
        return configService.value("Model", "model", "faultscope-llm");
    }

    private String prompt(String key, String resourcePath, String defaultContent) {
        if (promptTemplateService == null) {
            return defaultContent;
        }
        if (resourcePath == null || resourcePath.isBlank()) {
            return promptTemplateService.contentOrDefault(key, "", defaultContent);
        }
        return promptTemplateService.content(key, resourcePath);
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
