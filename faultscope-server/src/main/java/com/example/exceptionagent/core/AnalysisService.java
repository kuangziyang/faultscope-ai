package com.example.exceptionagent.core;

import com.example.exceptionagent.agent.AgentContext;
import com.example.exceptionagent.agent.AgentOutput;
import com.example.exceptionagent.agent.AgentRegistry;
import com.example.exceptionagent.agent.DiagnosisAgent;
import com.example.exceptionagent.agentscope.AgentScopeRuntime;
import com.example.exceptionagent.config.AgentCapabilityConfigService;
import com.example.exceptionagent.config.SupervisorProperties;
import com.example.exceptionagent.evidence.EvidenceBoard;
import com.example.exceptionagent.model.AgentRun;
import com.example.exceptionagent.model.AnalysisReport;
import com.example.exceptionagent.model.AnalysisTask;
import com.example.exceptionagent.model.EvidenceItem;
import com.example.exceptionagent.model.FinalDiagnosis;
import com.example.exceptionagent.model.HypothesisEvaluation;
import com.example.exceptionagent.model.ReasoningState;
import com.example.exceptionagent.model.ToolTask;
import com.example.exceptionagent.util.TaskDedup;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class AnalysisService {
    private static final Logger log = LoggerFactory.getLogger(AnalysisService.class);

    private final EvidenceBoard evidenceBoard;
    private final AgentRegistry agentRegistry;
    private final AgentScopeRuntime agentScopeRuntime;
    private final AgentCapabilityConfigService configService;
    private final SupervisorProperties supervisorProperties;
    private final TaskDedup taskDedup = new TaskDedup();

    @Autowired
    public AnalysisService(EvidenceBoard evidenceBoard, AgentRegistry agentRegistry, AgentScopeRuntime agentScopeRuntime,
                           AgentCapabilityConfigService configService, SupervisorProperties supervisorProperties) {
        this.evidenceBoard = evidenceBoard;
        this.agentRegistry = agentRegistry;
        this.agentScopeRuntime = agentScopeRuntime;
        this.configService = configService;
        this.supervisorProperties = supervisorProperties;
    }

    public AnalysisService(EvidenceBoard evidenceBoard, AgentRegistry agentRegistry, AgentScopeRuntime agentScopeRuntime) {
        this(evidenceBoard, agentRegistry, agentScopeRuntime, null, new SupervisorProperties(3));
    }

    public AnalysisResult analyze(String input) {
        return analyze(input, null);
    }

    public AnalysisResult analyze(String input, String sessionId) {
        return analyze(input, sessionId, AnalysisProgressListener.noop());
    }

    public AnalysisResult analyze(String input, String sessionId, AnalysisProgressListener progressListener) {
        AnalysisTask task = AnalysisTask.created(input);
        String agentScopeSessionId = sessionId == null || sessionId.isBlank() ? task.id() : sessionId;
        List<AgentRun> runs = new ArrayList<>();
        AgentContext context = new AgentContext(task, input, evidenceBoard);
        log.info("分析任务开始：taskId={} inputLength={}", task.id(), input == null ? 0 : input.length());
        publish(progressListener, task, runs);
        agentScopeRuntime.addUserMessage(agentScopeSessionId, input);

        // 先把用户输入压缩成结构化信号，后续 Agent 都围绕这些信号取证。
        task = task.withStatus(TaskStatus.INPUT_PARSED);
        log.info("分析阶段变更：taskId={} status={}", task.id(), task.status());
        runAgent(agentRegistry.inputAgent(), context, runs);
        publish(progressListener, task, runs);

        // 总控只读取 EvidenceBoard 摘要，让模型决定第一轮要查哪些领域。
        task = task.withStatus(TaskStatus.PLANNING);
        log.info("分析阶段变更：taskId={} status={}", task.id(), task.status());
        context = new AgentContext(task, input, evidenceBoard);
        ReasoningState plan = agentRegistry.supervisorAgent().plan(context);
        AgentOutput supervisorOutput = agentRegistry.supervisorAgent().runWithPlan(plan);
        log.info("Agent 执行完成：taskId={} agent={} producedEvidence={} recommendedAgents={} summary={}",
                task.id(), agentRegistry.supervisorAgent().name(), supervisorOutput.evidence().size(),
                supervisorOutput.recommendedAgents().size(), trimLog(supervisorOutput.summary()));
        runs.add(AgentRun.supervisorPlan("总控模型原始规划", plan));
        publish(progressListener, task, runs);
        log.info("总控生成取证计划：taskId={} hypotheses={} taskCount={} note={}",
                task.id(), plan.hypotheses().size(), plan.nextTasks().size(), trimLog(plan.reasoningNote()));
        agentScopeRuntime.addAssistantMessage(agentScopeSessionId, "SupervisorAgent", formatPlan("第一轮取证计划", plan));
        runs.add(AgentRun.supervisorPlan("第一轮取证计划", plan));
        publish(progressListener, task, runs);

        int maxRounds = maxReasoningRounds();

        // 按 H1/H2/H3 顺序论证。每个假设先执行绑定到该 H 的任务，再由总控判断是否补证、进入下一个 H 或提前结束。
        task = task.withStatus(TaskStatus.COLLECTING_EVIDENCE);
        log.info("分析阶段变更：taskId={} status={}", task.id(), task.status());
        context = new AgentContext(task, input, evidenceBoard);
        publish(progressListener, task, runs);

        task = task.withStatus(TaskStatus.REASONING);
        log.info("分析阶段变更：taskId={} status={} evidenceCount={}",
                task.id(), task.status(), evidenceBoard.list(task.id()).size());
        context = new AgentContext(task, input, evidenceBoard);
        publish(progressListener, task, runs);

        Set<String> executedTasks = new LinkedHashSet<>();
        Set<String> executedTaskIntents = new LinkedHashSet<>();
        Map<String, List<ToolTask>> executedTasksByHypothesis = new LinkedHashMap<>();
        boolean stopReasoning = false;
        for (HypothesisSlot hypothesis : hypothesisSlots(plan)) {
            if (stopReasoning) {
                break;
            }
            CapabilityCheck capabilityCheck = capabilityCheck(hypothesis);
            if (!capabilityCheck.sufficient()) {
                log.warn("跳过假设论证：taskId={} hypothesisId={} reason={}",
                        task.id(), hypothesis.id(), trimLog(capabilityCheck.reason()));
                runs.add(AgentRun.ok("SupervisorAgent", "开始论证 " + hypothesis.id() + "：" + hypothesis.text()));
                runs.add(AgentRun.hypothesisSkipped(hypothesis.id(), capabilityCheck.reason()));
                publish(progressListener, task, runs);
                continue;
            }
            log.info("开始按假设论证：taskId={} hypothesisId={} taskCount={}",
                    task.id(), hypothesis.id(), hypothesis.tasks().size());
            runs.add(AgentRun.ok("SupervisorAgent", "开始论证 " + hypothesis.id() + "：" + hypothesis.text()));
            publish(progressListener, task, runs);
            int evaluationRounds = 0;

            for (ToolTask toolTask : firstN(hypothesis.tasks(), 4)) {
                String taskKey = taskKey(toolTask);
                String intentKey = taskDedup.taskIntentKey(toolTask);
                if (executedTasks.add(taskKey) && executedTaskIntents.add(intentKey)) {
                    rememberTask(executedTasksByHypothesis, hypothesis.id(), toolTask);
                    runToolTask(toolTask, task, input, runs, agentScopeSessionId);
                    publish(progressListener, task, runs);
                }
            }

            while (evaluationRounds < maxRounds) {
                context = new AgentContext(task, input, evidenceBoard);
                HypothesisEvaluation evaluation = agentRegistry.supervisorAgent()
                        .evaluateHypothesis(context, hypothesis.id(), hypothesis.text(),
                                executedTasksByHypothesis.getOrDefault(hypothesis.id(), List.of()));
                evaluationRounds++;
                agentScopeRuntime.addAssistantMessage(agentScopeSessionId, "SupervisorAgent",
                        formatHypothesisEvaluation(evaluation));
                runs.add(AgentRun.hypothesisEvaluation(evaluation));
                publish(progressListener, task, runs);

                if (evaluation.stopReasoning()) {
                    log.info("总控基于假设提前结束论证：taskId={} hypothesisId={} status={} confidence={}",
                            task.id(), hypothesis.id(), evaluation.status(), evaluation.confidence());
                    stopReasoning = true;
                    break;
                }
                if ("REFUTED".equals(evaluation.status())) {
                    log.info("当前假设被反驳，进入下一个假设：taskId={} hypothesisId={}", task.id(), hypothesis.id());
                    break;
                }
                if (evaluation.nextTasks().isEmpty()) {
                    log.info("当前假设无追加取证任务，进入下一个假设：taskId={} hypothesisId={} status={}",
                            task.id(), hypothesis.id(), evaluation.status());
                    break;
                }
                boolean executedNewTask = false;
                for (ToolTask toolTask : firstN(evaluation.nextTasks(), 3)) {
                    String taskKey = taskKey(toolTask);
                    String intentKey = taskDedup.taskIntentKey(toolTask);
                    if (executedTaskIntents.contains(intentKey) || isSemanticDuplicate(toolTask, executedTaskIntents)) {
                        log.info("当前假设检测到语义重复取证任务，停止继续循环：taskId={} hypothesisId={} intentKey={} objective={}",
                                task.id(), hypothesis.id(), intentKey, trimLog(toolTask.objective()));
                        continue;
                    }
                    if (executedTasks.add(taskKey) && executedTaskIntents.add(intentKey)) {
                        rememberTask(executedTasksByHypothesis, hypothesis.id(), toolTask);
                        runToolTask(toolTask, task, input, runs, agentScopeSessionId);
                        publish(progressListener, task, runs);
                        executedNewTask = true;
                    }
                }
                if (!executedNewTask) {
                    log.info("当前假设重复下发已执行或语义相同的取证任务，停止继续循环：taskId={} hypothesisId={} status={}",
                            task.id(), hypothesis.id(), evaluation.status());
                    break;
                }
            }
        }
        FinalDiagnosis diagnosis = agentRegistry.supervisorAgent().diagnose(context);
        log.info("最终归因生成完成：taskId={} confidence={} rootCause={}",
                task.id(), diagnosis.confidence(), trimLog(diagnosis.rootCause()));
        agentScopeRuntime.addAssistantMessage(agentScopeSessionId, "SupervisorAgent",
                "最终归因：" + diagnosis.rootCause()
                        + "；置信度：" + Math.round(diagnosis.confidence() * 100) + "%"
                        + "；推理摘要：" + diagnosis.reasoningNote());
        runs.add(AgentRun.supervisorDiagnosis(diagnosis));
        publish(progressListener, task, runs);

        task = task.withStatus(TaskStatus.REPORTING);
        log.info("分析阶段变更：taskId={} status={}", task.id(), task.status());
        context = new AgentContext(task, input, evidenceBoard);
        publish(progressListener, task, runs);
        // 直接调用 reportAgent.run() 而不经过 runAgent()，避免输出进入 runs 显示在论证区
        AgentOutput reportOutput = agentRegistry.reportAgent().run(context);
        String reportAgentSummary = reportOutput.summary();
        publish(progressListener, task, runs);

        AnalysisReport report = buildReport(task.id(), diagnosis, reportAgentSummary);
        task = task.withStatus(TaskStatus.COMPLETED);
        log.info("分析任务完成：taskId={} status={} evidenceCount={} runCount={}",
                task.id(), task.status(), evidenceBoard.list(task.id()).size(), runs.size());
        AnalysisResult result = new AnalysisResult(task, report, evidenceBoard.list(task.id()), List.copyOf(runs));
        progressListener.onProgress(result);
        return result;
    }

    private void runToolTask(ToolTask toolTask, AnalysisTask task, String input, List<AgentRun> runs, String agentScopeSessionId) {
        DiagnosisAgent agent = agentRegistry.get(toolTask.targetAgent());
        if (agent == null) {
            log.warn("工具任务跳过：taskId={} targetAgent={} reason=unknown_agent objective={}",
                    task.id(), toolTask.targetAgent(), trimLog(toolTask.objective()));
            runs.add(AgentRun.ok(toolTask.targetAgent(), "跳过未知工具 Agent：" + toolTask.objective()));
            return;
        }
        log.info("工具任务开始：taskId={} agent={} objective={} queryCount={}",
                task.id(), agent.name(), trimLog(toolTask.objective()), toolTask.queries().size());
        AgentContext context = new AgentContext(task, input, evidenceBoard, toolTask);
        AgentOutput output = runAgent(agent, context, runs);
        agentScopeRuntime.addToolMessage(agentScopeSessionId, agent.name(), output.summary());
        log.info("工具任务完成：taskId={} agent={} evidenceCount={}",
                task.id(), agent.name(), evidenceBoard.list(task.id()).size());
    }

    private AgentOutput runAgent(DiagnosisAgent agent, AgentContext context, List<AgentRun> runs) {
        log.info("Agent 开始执行：taskId={} agent={}", context.task().id(), agent.name());
        AgentOutput output = agent.run(context);
        // 工具 Agent 不直接改最终结论，只把证据包写入 EvidenceBoard。
        for (EvidenceItem item : output.evidence()) {
            evidenceBoard.append(bindHypotheses(item, context.toolTask()));
        }
        log.info("Agent 执行完成：taskId={} agent={} producedEvidence={} recommendedAgents={} summary={}",
                context.task().id(), agent.name(), output.evidence().size(),
                output.recommendedAgents().size(), trimLog(output.summary()));
        runs.add(AgentRun.ok(agent.name(), output.summary()));
        return output;
    }

    private AnalysisReport buildReport(String taskId, FinalDiagnosis diagnosis, String reportAgentSummary) {
        String llmText = reportAgentSummary.replaceFirst("^报告已生成：", "");
        if (diagnosis != null) {
            List<String> suggestions = new ArrayList<>(diagnosis.repairSuggestions());
            return new AnalysisReport(
                    diagnosis.rootCause(),
                    diagnosis.confidence(),
                    diagnosis.evidenceChain(),
                    suggestions,
                    "总控推理摘要：" + diagnosis.reasoningNote() + "\n报告生成摘要：" + llmText
            );
        }
        List<String> chain = evidenceBoard.list(taskId).stream()
                .map(item -> item.sourceAgent() + "：" + item.summary())
                .toList();
        return new AnalysisReport(
                "当前证据不足以确认单一根因。",
                0.35,
                chain,
                List.of("补充完整异常堆栈、traceId、服务名和发生时间窗口"),
                "报告生成摘要：" + llmText
        );
    }

    private void publish(AnalysisProgressListener progressListener, AnalysisTask task, List<AgentRun> runs) {
        progressListener.onProgress(new AnalysisResult(
                task,
                new AnalysisReport("分析进行中", 0.0, List.of(), List.of(), ""),
                evidenceBoard.list(task.id()),
                List.copyOf(runs)
        ));
    }

    private <T> List<T> firstN(List<T> values, int n) {
        return values.stream().limit(Math.max(0, n)).toList();
    }

    private String formatPlan(String title, ReasoningState plan) {
        String tasks = plan.nextTasks().stream()
                .map(task -> task.targetAgent() + " -> " + task.objective()
                        + "；查询：" + String.join(", ", task.queries())
                        + "；假设：" + hypothesisLabel(task.hypothesisIds()))
                .reduce((left, right) -> left + " | " + right)
                .orElse("无工具调用");
        return title + "：假设=" + String.join("；", plan.hypotheses())
                + "；原因=" + plan.reasoningNote()
                + "；工具=" + tasks;
    }

    private String formatFollowups(List<ToolTask> followups) {
        if (followups.isEmpty()) {
            return "第二轮取证计划：当前证据已足够形成初步归因，不追加工具调用";
        }
        String tasks = followups.stream()
                .map(task -> task.targetAgent() + " -> " + task.objective()
                        + "；假设：" + hypothesisLabel(task.hypothesisIds()))
                .reduce((left, right) -> left + " | " + right)
                .orElse("");
        return "第二轮取证计划：基于 EvidenceBoard 追加验证：" + tasks;
    }

    private String formatRoundFollowups(int round, int maxRounds, List<ToolTask> followups) {
        if (followups.isEmpty()) {
            return "第 " + round + "/" + maxRounds + " 轮论证：总控判断当前证据已足够，不追加工具调用";
        }
        String tasks = followups.stream()
                .map(task -> task.targetAgent() + " -> " + task.objective()
                        + "；假设：" + hypothesisLabel(task.hypothesisIds()))
                .reduce((left, right) -> left + " | " + right)
                .orElse("");
        return "第 " + round + "/" + maxRounds + " 轮论证：总控追加取证：" + tasks;
    }

    private String formatHypothesisEvaluation(HypothesisEvaluation evaluation) {
        String tasks = evaluation.nextTasks().isEmpty()
                ? "无追加取证"
                : evaluation.nextTasks().stream()
                .map(task -> task.targetAgent() + " -> " + task.objective())
                .reduce((left, right) -> left + " | " + right)
                .orElse("无追加取证");
        return evaluation.hypothesisId() + " 论证结果：" + evaluation.status()
                + "；置信度：" + Math.round(evaluation.confidence() * 100) + "%"
                + "；是否停止：" + evaluation.stopReasoning()
                + "；追加任务：" + tasks
                + "；说明：" + evaluation.reasoningNote();
    }

    private List<HypothesisSlot> hypothesisSlots(ReasoningState plan) {
        Map<String, HypothesisSlotBuilder> slots = new LinkedHashMap<>();
        for (int i = 0; i < plan.hypotheses().size(); i++) {
            String text = plan.hypotheses().get(i);
            String id = hypothesisId(text, i + 1);
            slots.putIfAbsent(id, new HypothesisSlotBuilder(id, text));
        }
        if (slots.isEmpty()) {
            slots.put("H1", new HypothesisSlotBuilder("H1", "H1: 默认假设"));
        }
        for (ToolTask task : plan.nextTasks()) {
            List<String> ids = task.hypothesisIds().isEmpty() ? List.of(slots.keySet().iterator().next()) : task.hypothesisIds();
            for (String id : ids) {
                slots.computeIfAbsent(id, value -> new HypothesisSlotBuilder(value, value + ": 未在 hypotheses 中声明的假设"))
                        .tasks()
                        .add(task);
            }
        }
        return slots.values().stream().map(HypothesisSlotBuilder::build).toList();
    }

    private String hypothesisId(String text, int fallbackIndex) {
        Matcher matcher = Pattern.compile("\\bH\\d+\\b").matcher(text == null ? "" : text);
        return matcher.find() ? matcher.group() : "H" + fallbackIndex;
    }

    private String taskKey(ToolTask task) {
        return task.targetAgent() + "|" + task.objective() + "|" + String.join(",", task.queries())
                + "|" + String.join(",", task.hypothesisIds());
    }


    private boolean isSemanticDuplicate(ToolTask candidate, Set<String> existingIntentKeys) {
        return taskDedup.isDuplicate(candidate, existingIntentKeys);
    }

    private EvidenceItem bindHypotheses(EvidenceItem item, ToolTask toolTask) {
        if (toolTask == null) {
            return item;
        }
        EvidenceItem enriched = new EvidenceItem(
                item.id(), item.taskId(), item.sourceAgent(), item.sourceTool(), item.type(),
                item.artifactKind(), item.stance(),
                item.evidenceGaps().isEmpty() ? toolTask.evidenceGaps() : item.evidenceGaps(),
                item.acceptanceCriteria().isEmpty() ? toolTask.acceptanceCriteria() : item.acceptanceCriteria(),
                item.task(), item.summary(), item.excerpt(), item.signals(), item.hypothesisIds(),
                item.confidence(), item.createdAt()
        );
        if (toolTask.hypothesisIds().isEmpty() || !enriched.hypothesisIds().isEmpty()) {
            return enriched;
        }
        return enriched.withHypothesisIds(toolTask.hypothesisIds());
    }

    private void rememberTask(Map<String, List<ToolTask>> executedTasksByHypothesis, String hypothesisId, ToolTask task) {
        executedTasksByHypothesis.computeIfAbsent(hypothesisId, ignored -> new ArrayList<>()).add(task);
    }

    private String hypothesisLabel(List<String> hypothesisIds) {
        return hypothesisIds == null || hypothesisIds.isEmpty() ? "未绑定" : String.join(",", hypothesisIds);
    }

    private CapabilityCheck capabilityCheck(HypothesisSlot hypothesis) {
        if (hypothesis.tasks().isEmpty()) {
            return new CapabilityCheck(false, "当前假设没有可执行的取证任务，可能需要尚未配置的 Agent 能力。");
        }
        List<String> unavailable = new ArrayList<>();
        int executableCount = 0;
        for (ToolTask task : hypothesis.tasks()) {
            DiagnosisAgent agent = agentRegistry.get(task.targetAgent());
            if (agent == null) {
                unavailable.add(task.targetAgent() + " 不存在：" + task.objective());
                continue;
            }
            if (!agentEnabled(task.targetAgent())) {
                unavailable.add(task.targetAgent() + " 已停用：" + task.objective());
                continue;
            }
            executableCount++;
        }
        if (!unavailable.isEmpty()) {
            return new CapabilityCheck(false, "当前假设所需取证能力不可用：" + String.join("；", unavailable));
        }
        if (executableCount == 0) {
            String reason = unavailable.isEmpty()
                    ? "当前假设没有可执行的取证 Agent。"
                    : "当前假设所需取证能力不可用：" + String.join("；", unavailable);
            return new CapabilityCheck(false, reason);
        }
        return new CapabilityCheck(true, "当前假设具备可执行取证能力。");
    }

    private boolean agentEnabled(String agentName) {
        if (configService == null) {
            return true;
        }
        return !"false".equalsIgnoreCase(configService.value(agentName, "enabled", "true"));
    }

    private int maxReasoningRounds() {
        int configured = configService == null
                ? supervisorProperties.maxReasoningRounds()
                : configService.intValue("SupervisorAgent", "maxReasoningRounds", supervisorProperties.maxReasoningRounds());
        return Math.max(1, Math.min(configured, 20));
    }

    private String trimLog(String value) {
        if (value == null) {
            return "";
        }
        String normalized = value.replace('\n', ' ').replace('\r', ' ').trim();
        return normalized.length() > 180 ? normalized.substring(0, 180) + "..." : normalized;
    }

    private record HypothesisSlot(String id, String text, List<ToolTask> tasks) {
    }

    private record CapabilityCheck(boolean sufficient, String reason) {
    }

    private record HypothesisSlotBuilder(String id, String text, List<ToolTask> tasks) {
        private HypothesisSlotBuilder(String id, String text) {
            this(id, text, new ArrayList<>());
        }

        private HypothesisSlot build() {
            return new HypothesisSlot(id, text, List.copyOf(tasks));
        }
    }
}
