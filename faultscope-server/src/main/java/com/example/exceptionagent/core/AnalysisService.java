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
        List<DebugTraceEvent> debugTraces = new ArrayList<>();
        DebugTraceContext.start(debugTraces);
        AgentContext context = new AgentContext(task, input, evidenceBoard);
        log.info("分析任务开始：taskId={} inputLength={}", task.id(), input == null ? 0 : input.length());
        publish(progressListener, task, runs, debugTraces);
        agentScopeRuntime.addUserMessage(agentScopeSessionId, input);

        // 先把用户输入压缩成结构化信号，后续 Agent 都围绕这些信号取证。
        task = task.withStatus(TaskStatus.INPUT_PARSED);
        log.info("分析阶段变更：taskId={} status={}", task.id(), task.status());
        runAgent(agentRegistry.inputAgent(), context, runs, debugTraces, "INPUT_PARSE");
        publish(progressListener, task, runs, debugTraces);

        // 总控先做知识路由，再由 KnowledgeAgent 检索 LLM Wiki 卡片并提炼经验。
        task = task.withStatus(TaskStatus.COLLECTING_EVIDENCE);
        log.info("分析阶段变更：taskId={} phase=KNOWLEDGE_ROUTE_START status={} evidenceCount={}",
                task.id(), task.status(), evidenceBoard.list(task.id()).size());
        context = new AgentContext(task, input, evidenceBoard);
        String knowledgeRouteDebugInput = supervisorKnowledgeRouteDebugInput(context);
        long knowledgeRouteStartedAt = System.nanoTime();
        ReasoningState knowledgePlan = agentRegistry.supervisorAgent().routeKnowledge(context);
        debugTraces.add(DebugTraceEvent.of("KNOWLEDGE_ROUTE", agentRegistry.supervisorAgent().name(),
                "总控生成假设前知识检索计划", knowledgeRouteDebugInput, debugPlanOutput(knowledgePlan),
                elapsedMs(knowledgeRouteStartedAt), "SUCCESS", ""));
        runs.add(AgentRun.supervisorPlan("假设前知识检索计划", knowledgePlan));
        publish(progressListener, task, runs, debugTraces);
        int knowledgeTaskIndex = 0;
        for (ToolTask knowledgeTask : firstN(knowledgePlan.nextTasks(), 3)) {
            knowledgeTaskIndex++;
            log.info("总控下发知识检索任务：taskId={} phase=KNOWLEDGE_ROUTE_TASK taskIndex={} agent={} objective={} queries={}",
                    task.id(), knowledgeTaskIndex, knowledgeTask.targetAgent(), trimLog(knowledgeTask.objective()),
                    trimLog(String.join(" | ", knowledgeTask.queries())));
            runToolTask(knowledgeTask, task, input, runs, agentScopeSessionId, "PRE_PLAN", 0, "KNOWLEDGE_PRE_PLAN", debugTraces);
        }
        publish(progressListener, task, runs, debugTraces);

        // 总控只读取 EvidenceBoard 摘要，让模型决定第一轮要查哪些领域。
        task = task.withStatus(TaskStatus.PLANNING);
        log.info("分析阶段变更：taskId={} phase=PLAN_START status={} evidenceCount={}",
                task.id(), task.status(), evidenceBoard.list(task.id()).size());
        context = new AgentContext(task, input, evidenceBoard);
        String planDebugInput = supervisorPlanDebugInput(context);
        long planStartedAt = System.nanoTime();
        ReasoningState plan = agentRegistry.supervisorAgent().plan(context);
        debugTraces.add(DebugTraceEvent.of("PLAN", agentRegistry.supervisorAgent().name(), "总控生成假设和取证计划",
                planDebugInput, debugPlanOutput(plan), elapsedMs(planStartedAt), "SUCCESS", ""));
        AgentOutput supervisorOutput = agentRegistry.supervisorAgent().runWithPlan(plan);
        log.info("Agent 执行完成：taskId={} agent={} producedEvidence={} recommendedAgents={} summary={}",
                task.id(), agentRegistry.supervisorAgent().name(), supervisorOutput.evidence().size(),
                supervisorOutput.recommendedAgents().size(), trimLog(supervisorOutput.summary()));
        runs.add(AgentRun.supervisorPlan("总控模型原始规划", plan));
        publish(progressListener, task, runs, debugTraces);
        log.info("总控生成取证计划：taskId={} phase=PLAN_DONE hypotheses={} taskCount={} note={}",
                task.id(), plan.hypotheses().size(), plan.nextTasks().size(), trimLog(plan.reasoningNote()));
        logPlanDetails(task, plan);
        agentScopeRuntime.addAssistantMessage(agentScopeSessionId, "SupervisorAgent", formatPlan("第一轮取证计划", plan));
        runs.add(AgentRun.supervisorPlan("第一轮取证计划", plan));
        publish(progressListener, task, runs, debugTraces);

        int maxRounds = maxReasoningRounds();

        // 按 H1/H2/H3 顺序论证。每个假设先执行绑定到该 H 的任务，再由总控判断是否补证、进入下一个 H 或提前结束。
        task = task.withStatus(TaskStatus.COLLECTING_EVIDENCE);
        log.info("分析阶段变更：taskId={} phase=EVIDENCE_READY status={}", task.id(), task.status());
        context = new AgentContext(task, input, evidenceBoard);
        publish(progressListener, task, runs, debugTraces);

        task = task.withStatus(TaskStatus.REASONING);
        log.info("分析阶段变更：taskId={} phase=REASONING_START status={} evidenceCount={}",
                task.id(), task.status(), evidenceBoard.list(task.id()).size());
        context = new AgentContext(task, input, evidenceBoard);
        publish(progressListener, task, runs, debugTraces);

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
                log.warn("跳过假设论证：taskId={} phase=HYPOTHESIS_SKIP hypothesisId={} reason={} hypothesis={}",
                        task.id(), hypothesis.id(), trimLog(capabilityCheck.reason()), trimLog(hypothesis.text()));
                runs.add(AgentRun.ok("SupervisorAgent", "开始论证 " + hypothesis.id() + "：" + hypothesis.text()));
                runs.add(AgentRun.hypothesisSkipped(hypothesis.id(), capabilityCheck.reason()));
                publish(progressListener, task, runs, debugTraces);
                continue;
            }
            log.info("开始按假设论证：taskId={} phase=HYPOTHESIS_START hypothesisId={} maxRounds={} taskCount={} hypothesis={}",
                    task.id(), hypothesis.id(), maxRounds, hypothesis.tasks().size(), trimLog(hypothesis.text()));
            runs.add(AgentRun.ok("SupervisorAgent", "开始论证 " + hypothesis.id() + "：" + hypothesis.text()));
            publish(progressListener, task, runs, debugTraces);
            int evaluationRounds = 0;

            int initialTaskIndex = 0;
            for (ToolTask toolTask : firstN(hypothesis.tasks(), 4)) {
                initialTaskIndex++;
                String taskKey = taskKey(toolTask);
                String intentKey = taskDedup.taskIntentKey(toolTask);
                if (executedTasks.add(taskKey) && executedTaskIntents.add(intentKey)) {
                    rememberTask(executedTasksByHypothesis, hypothesis.id(), toolTask);
                    log.info("准备执行初始取证：taskId={} phase=EVIDENCE_INITIAL hypothesisId={} round=0 taskIndex={} agent={} taskKind={} objective={} queries={}",
                            task.id(), hypothesis.id(), initialTaskIndex, toolTask.targetAgent(), toolTask.taskKind(),
                            trimLog(toolTask.objective()), trimLog(String.join(" | ", toolTask.queries())));
                    runToolTask(toolTask, task, input, runs, agentScopeSessionId, hypothesis.id(), 0, "INITIAL", debugTraces);
                    publish(progressListener, task, runs, debugTraces);
                } else {
                    log.info("跳过重复初始取证：taskId={} phase=EVIDENCE_INITIAL_DUPLICATE hypothesisId={} round=0 taskIndex={} agent={} intentKey={} objective={}",
                            task.id(), hypothesis.id(), initialTaskIndex, toolTask.targetAgent(), intentKey, trimLog(toolTask.objective()));
                }
            }

            while (evaluationRounds < maxRounds) {
                context = new AgentContext(task, input, evidenceBoard);
                int nextRound = evaluationRounds + 1;
                log.info("总控开始评估假设：taskId={} phase=HYPOTHESIS_EVALUATE_START hypothesisId={} round={} maxRounds={} evidenceCount={} executedTaskCount={}",
                        task.id(), hypothesis.id(), nextRound, maxRounds, evidenceBoard.list(task.id()).size(),
                        executedTasksByHypothesis.getOrDefault(hypothesis.id(), List.of()).size());
                String evaluationDebugInput = supervisorEvaluationDebugInput(task, input, hypothesis,
                        executedTasksByHypothesis.getOrDefault(hypothesis.id(), List.of()));
                long evaluationStartedAt = System.nanoTime();
                HypothesisEvaluation evaluation = agentRegistry.supervisorAgent()
                        .evaluateHypothesis(context, hypothesis.id(), hypothesis.text(),
                                executedTasksByHypothesis.getOrDefault(hypothesis.id(), List.of()));
                evaluationRounds++;
                debugTraces.add(DebugTraceEvent.of("HYPOTHESIS_EVALUATION", agentRegistry.supervisorAgent().name(),
                        hypothesis.id() + " 第 " + evaluationRounds + " 轮评判",
                        evaluationDebugInput, debugEvaluationOutput(evaluation),
                        elapsedMs(evaluationStartedAt), "SUCCESS", ""));
                log.info("总控完成假设评估：taskId={} phase=HYPOTHESIS_EVALUATE_DONE hypothesisId={} round={} status={} confidence={} stopReasoning={} nextTaskCount={} note={}",
                        task.id(), hypothesis.id(), evaluationRounds, evaluation.status(), evaluation.confidence(),
                        evaluation.stopReasoning(), evaluation.nextTasks().size(), trimLog(evaluation.reasoningNote()));
                agentScopeRuntime.addAssistantMessage(agentScopeSessionId, "SupervisorAgent",
                        formatHypothesisEvaluation(evaluation));
                runs.add(AgentRun.hypothesisEvaluation(evaluation));
                publish(progressListener, task, runs, debugTraces);

                if (evaluation.stopReasoning()) {
                    log.info("总控基于假设提前结束论证：taskId={} phase=REASONING_STOP hypothesisId={} round={} status={} confidence={}",
                            task.id(), hypothesis.id(), evaluationRounds, evaluation.status(), evaluation.confidence());
                    stopReasoning = true;
                    break;
                }
                if ("REFUTED".equals(evaluation.status())) {
                    log.info("当前假设被反驳，进入下一个假设：taskId={} phase=HYPOTHESIS_END hypothesisId={} round={} reason=REFUTED",
                            task.id(), hypothesis.id(), evaluationRounds);
                    break;
                }
                if (evaluation.nextTasks().isEmpty()) {
                    log.info("当前假设无追加取证任务，进入下一个假设：taskId={} phase=HYPOTHESIS_END hypothesisId={} round={} reason=NO_FOLLOWUP status={}",
                            task.id(), hypothesis.id(), evaluationRounds, evaluation.status());
                    break;
                }
                boolean executedNewTask = false;
                int followupTaskIndex = 0;
                for (ToolTask toolTask : firstN(evaluation.nextTasks(), 3)) {
                    followupTaskIndex++;
                    String taskKey = taskKey(toolTask);
                    String intentKey = taskDedup.taskIntentKey(toolTask);
                    if (executedTaskIntents.contains(intentKey) || isSemanticDuplicate(toolTask, executedTaskIntents)) {
                        log.info("当前假设检测到语义重复取证任务：taskId={} phase=EVIDENCE_FOLLOWUP_DUPLICATE hypothesisId={} round={} taskIndex={} agent={} intentKey={} objective={}",
                                task.id(), hypothesis.id(), evaluationRounds, followupTaskIndex, toolTask.targetAgent(),
                                intentKey, trimLog(toolTask.objective()));
                        continue;
                    }
                    if (executedTasks.add(taskKey) && executedTaskIntents.add(intentKey)) {
                        rememberTask(executedTasksByHypothesis, hypothesis.id(), toolTask);
                        log.info("准备执行追加取证：taskId={} phase=EVIDENCE_FOLLOWUP hypothesisId={} round={} taskIndex={} agent={} taskKind={} objective={} queries={}",
                                task.id(), hypothesis.id(), evaluationRounds, followupTaskIndex, toolTask.targetAgent(),
                                toolTask.taskKind(), trimLog(toolTask.objective()), trimLog(String.join(" | ", toolTask.queries())));
                        runToolTask(toolTask, task, input, runs, agentScopeSessionId, hypothesis.id(), evaluationRounds, "FOLLOWUP", debugTraces);
                        publish(progressListener, task, runs, debugTraces);
                        executedNewTask = true;
                    }
                }
                if (!executedNewTask) {
                    log.info("当前假设重复下发已执行或语义相同的取证任务，停止继续循环：taskId={} phase=HYPOTHESIS_END hypothesisId={} round={} reason=DUPLICATE_ONLY status={}",
                            task.id(), hypothesis.id(), evaluationRounds, evaluation.status());
                    break;
                }
            }
        }
        log.info("总控开始最终归因：taskId={} phase=DIAGNOSIS_START evidenceCount={}",
                task.id(), evidenceBoard.list(task.id()).size());
        String diagnosisDebugInput = supervisorDiagnosisDebugInput(task, input);
        long diagnosisStartedAt = System.nanoTime();
        FinalDiagnosis diagnosis = agentRegistry.supervisorAgent().diagnose(context);
        debugTraces.add(DebugTraceEvent.of("DIAGNOSIS", agentRegistry.supervisorAgent().name(), "总控最终归因",
                diagnosisDebugInput, debugDiagnosisOutput(diagnosis), elapsedMs(diagnosisStartedAt), "SUCCESS", ""));
        log.info("最终归因生成完成：taskId={} phase=DIAGNOSIS_DONE confidence={} rootCause={}",
                task.id(), diagnosis.confidence(), trimLog(diagnosis.rootCause()));
        agentScopeRuntime.addAssistantMessage(agentScopeSessionId, "SupervisorAgent",
                "最终归因：" + diagnosis.rootCause()
                        + "；置信度：" + Math.round(diagnosis.confidence() * 100) + "%"
                        + "；推理摘要：" + diagnosis.reasoningNote());
        runs.add(AgentRun.supervisorDiagnosis(diagnosis));
        publish(progressListener, task, runs, debugTraces);

        task = task.withStatus(TaskStatus.REPORTING);
        log.info("分析阶段变更：taskId={} phase=REPORT_START status={}", task.id(), task.status());
        context = new AgentContext(task, input, evidenceBoard);
        publish(progressListener, task, runs, debugTraces);
        // 直接调用 reportAgent.run() 而不经过 runAgent()，避免输出进入 runs 显示在论证区
        String reportDebugInput = "EvidenceBoard：\n" + evidenceBoard.summary(task.id(), 6000).text();
        long reportStartedAt = System.nanoTime();
        AgentOutput reportOutput = agentRegistry.reportAgent().run(context);
        debugTraces.add(DebugTraceEvent.of("REPORT", agentRegistry.reportAgent().name(), "生成根因报告",
                reportDebugInput, reportOutput.summary(), elapsedMs(reportStartedAt), "SUCCESS", ""));
        String reportAgentSummary = reportOutput.summary();
        publish(progressListener, task, runs, debugTraces);

        AnalysisReport report = buildReport(task.id(), diagnosis, reportAgentSummary);
        task = task.withStatus(TaskStatus.COMPLETED);
        log.info("分析任务完成：taskId={} phase=ANALYSIS_DONE status={} evidenceCount={} runCount={}",
                task.id(), task.status(), evidenceBoard.list(task.id()).size(), runs.size());
        AnalysisResult result = new AnalysisResult(task, report, evidenceBoard.list(task.id()), List.copyOf(runs), List.copyOf(debugTraces));
        progressListener.onProgress(result);
        DebugTraceContext.clear();
        return result;
    }

    private void runToolTask(ToolTask toolTask, AnalysisTask task, String input, List<AgentRun> runs,
                             String agentScopeSessionId, String hypothesisId, int round, String evidencePhase,
                             List<DebugTraceEvent> debugTraces) {
        DiagnosisAgent agent = agentRegistry.get(toolTask.targetAgent());
        if (agent == null) {
            log.warn("工具任务跳过：taskId={} phase=TOOL_SKIP evidencePhase={} hypothesisId={} round={} targetAgent={} reason=unknown_agent objective={}",
                    task.id(), evidencePhase, hypothesisId, round, toolTask.targetAgent(), trimLog(toolTask.objective()));
            runs.add(AgentRun.ok(toolTask.targetAgent(), "跳过未知工具 Agent：" + toolTask.objective()));
            return;
        }
        int beforeEvidenceCount = evidenceBoard.list(task.id()).size();
        log.info("工具任务开始：taskId={} phase=TOOL_START evidencePhase={} hypothesisId={} round={} agent={} taskKind={} objective={} queryCount={} acceptanceCriteria={} evidenceGaps={}",
                task.id(), evidencePhase, hypothesisId, round, agent.name(), toolTask.taskKind(),
                trimLog(toolTask.objective()), toolTask.queries().size(),
                trimLog(String.join(" | ", toolTask.acceptanceCriteria())),
                trimLog(String.join(" | ", toolTask.evidenceGaps())));
        AgentContext context = new AgentContext(task, input, evidenceBoard, toolTask);
        AgentOutput output = runAgent(agent, context, runs, debugTraces,
                "TOOL_AGENT_" + evidencePhase + "_" + hypothesisId + "_R" + round);
        agentScopeRuntime.addToolMessage(agentScopeSessionId, agent.name(), output.summary());
        int afterEvidenceCount = evidenceBoard.list(task.id()).size();
        log.info("工具任务完成：taskId={} phase=TOOL_DONE evidencePhase={} hypothesisId={} round={} agent={} producedEvidence={} evidenceBefore={} evidenceAfter={} summary={}",
                task.id(), evidencePhase, hypothesisId, round, agent.name(), output.evidence().size(),
                beforeEvidenceCount, afterEvidenceCount, trimLog(output.summary()));
    }

    private AgentOutput runAgent(DiagnosisAgent agent, AgentContext context, List<AgentRun> runs,
                                 List<DebugTraceEvent> debugTraces, String phase) {
        log.info("Agent 开始执行：taskId={} agent={}", context.task().id(), agent.name());
        String debugInput = agentDebugInput(context);
        long startedAt = System.nanoTime();
        AgentOutput output = agent.run(context);
        debugTraces.add(DebugTraceEvent.of(phase, agent.name(), agentAction(agent, context),
                debugInput, agentDebugOutput(output), elapsedMs(startedAt), "SUCCESS", ""));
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

    private String agentDebugInput(AgentContext context) {
        if (context.toolTask() == null) {
            return "用户输入：\n" + context.input()
                    + "\n\nEvidenceBoard：\n" + context.board().summary(context.task().id(), 4096).text();
        }
        ToolTask toolTask = context.toolTask();
        return """
                总控下达的取证命令：
                agent=%s
                taskKind=%s
                objective=%s
                hypothesisIds=%s
                queries=%s
                evidenceGaps=%s
                acceptanceCriteria=%s
                """.formatted(
                toolTask.targetAgent(),
                toolTask.taskKind(),
                toolTask.objective(),
                hypothesisLabel(toolTask.hypothesisIds()),
                String.join("\n", toolTask.queries()),
                String.join("\n", toolTask.evidenceGaps()),
                String.join("\n", toolTask.acceptanceCriteria())
        );
    }

    private String agentDebugOutput(AgentOutput output) {
        String evidence = output.evidence().stream()
                .map(item -> "- " + item.sourceAgent() + " / " + item.sourceTool()
                        + " / stance=" + item.stance()
                        + " / confidence=" + item.confidence()
                        + "\n  task=" + item.task()
                        + "\n  summary=" + item.summary()
                        + "\n  signals=" + String.join(", ", item.signals()))
                .reduce((left, right) -> left + "\n" + right)
                .orElse("无新增 EvidenceItem");
        return "AgentOutput.summary：\n" + output.summary()
                + "\n\nEvidence：\n" + evidence
                + "\n\nRecommendedAgents：\n" + String.join(", ", output.recommendedAgents());
    }

    private String agentAction(DiagnosisAgent agent, AgentContext context) {
        if (context.toolTask() != null) {
            return context.toolTask().objective();
        }
        return agent.name().equals("InputAgent") ? "解析用户输入并提炼结构化信号" : "执行 Agent";
    }

    private String supervisorPlanDebugInput(AgentContext context) {
        return "用户输入：\n" + context.input()
                + "\n\nEvidenceBoard：\n" + context.board().summary(context.task().id(), 4096).text();
    }

    private String supervisorKnowledgeRouteDebugInput(AgentContext context) {
        return "用户输入：\n" + context.input()
                + "\n\nEvidenceBoard：\n" + context.board().summary(context.task().id(), 4096).text();
    }

    private String supervisorEvaluationDebugInput(AnalysisTask task, String input, HypothesisSlot hypothesis,
                                                  List<ToolTask> executedTasks) {
        String tasks = executedTasks.stream()
                .map(toolTask -> "- " + toolTask.targetAgent() + "：" + toolTask.objective()
                        + "；taskKind=" + toolTask.taskKind()
                        + "；queries=" + String.join(" | ", toolTask.queries()))
                .reduce((left, right) -> left + "\n" + right)
                .orElse("无已执行取证命令");
        return """
                当前假设：
                %s

                已执行取证命令：
                %s

                用户输入：
                %s

                EvidenceBoard：
                %s
                """.formatted(hypothesis.text(), tasks, input, evidenceBoard.summary(task.id(), 6000).text());
    }

    private String supervisorDiagnosisDebugInput(AnalysisTask task, String input) {
        return "用户输入：\n" + input
                + "\n\nEvidenceBoard：\n" + evidenceBoard.summary(task.id(), 6000).text();
    }

    private String debugPlanOutput(ReasoningState plan) {
        String tasks = plan.nextTasks().stream()
                .map(toolTask -> "- " + toolTask.targetAgent()
                        + " / " + toolTask.taskKind()
                        + " / " + toolTask.objective()
                        + " / H=" + hypothesisLabel(toolTask.hypothesisIds()))
                .reduce((left, right) -> left + "\n" + right)
                .orElse("无工具调用");
        return "hypotheses：\n" + String.join("\n", plan.hypotheses())
                + "\n\ntasks：\n" + tasks
                + "\n\nreasoningNote：\n" + plan.reasoningNote();
    }

    private String debugEvaluationOutput(HypothesisEvaluation evaluation) {
        String nextTasks = evaluation.nextTasks().stream()
                .map(toolTask -> "- " + toolTask.targetAgent() + " / " + toolTask.taskKind() + " / " + toolTask.objective())
                .reduce((left, right) -> left + "\n" + right)
                .orElse("无追加取证命令");
        return "hypothesisId=" + evaluation.hypothesisId()
                + "\nstatus=" + evaluation.status()
                + "\nconfidence=" + evaluation.confidence()
                + "\nstopReasoning=" + evaluation.stopReasoning()
                + "\nnextTasks：\n" + nextTasks
                + "\nreasoningNote：\n" + evaluation.reasoningNote();
    }

    private String debugDiagnosisOutput(FinalDiagnosis diagnosis) {
        return "rootCause=" + diagnosis.rootCause()
                + "\nconfidence=" + diagnosis.confidence()
                + "\nevidenceChain：\n" + String.join("\n", diagnosis.evidenceChain())
                + "\nrepairSuggestions：\n" + String.join("\n", diagnosis.repairSuggestions())
                + "\nreasoningNote：\n" + diagnosis.reasoningNote();
    }

    private long elapsedMs(long startedAtNanos) {
        return Math.max(0, (System.nanoTime() - startedAtNanos) / 1_000_000);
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

    private void publish(AnalysisProgressListener progressListener, AnalysisTask task, List<AgentRun> runs,
                         List<DebugTraceEvent> debugTraces) {
        progressListener.onProgress(new AnalysisResult(
                task,
                new AnalysisReport("分析进行中", 0.0, List.of(), List.of(), ""),
                evidenceBoard.list(task.id()),
                List.copyOf(runs),
                List.copyOf(debugTraces)
        ));
    }

    private <T> List<T> firstN(List<T> values, int n) {
        return values.stream().limit(Math.max(0, n)).toList();
    }

    private void logPlanDetails(AnalysisTask task, ReasoningState plan) {
        for (int i = 0; i < plan.hypotheses().size(); i++) {
            log.info("总控计划假设：taskId={} phase=PLAN_HYPOTHESIS hypothesisIndex={} hypothesisId={} hypothesis={}",
                    task.id(), i + 1, hypothesisId(plan.hypotheses().get(i), i + 1), trimLog(plan.hypotheses().get(i)));
        }
        for (int i = 0; i < plan.nextTasks().size(); i++) {
            ToolTask toolTask = plan.nextTasks().get(i);
            log.info("总控计划任务：taskId={} phase=PLAN_TASK taskIndex={} hypothesisIds={} agent={} taskKind={} objective={} queries={} acceptanceCriteria={} evidenceGaps={}",
                    task.id(), i + 1, hypothesisLabel(toolTask.hypothesisIds()), toolTask.targetAgent(),
                    toolTask.taskKind(), trimLog(toolTask.objective()),
                    trimLog(String.join(" | ", toolTask.queries())),
                    trimLog(String.join(" | ", toolTask.acceptanceCriteria())),
                    trimLog(String.join(" | ", toolTask.evidenceGaps())));
        }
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
                item.stance(),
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
