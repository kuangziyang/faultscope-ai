package com.example.exceptionagent.agent;

import com.example.exceptionagent.agentscope.AgentScopeSupervisorRunner;
import com.example.exceptionagent.llm.LlmClient;
import com.example.exceptionagent.model.*;
import com.example.exceptionagent.supervisor.prompt.*;
import com.example.exceptionagent.supervisor.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.util.List;

public class SupervisorAgent implements DiagnosisAgent {
    private static final Logger log = LoggerFactory.getLogger(SupervisorAgent.class);

    private final AgentScopeSupervisorRunner supervisorRunner;
    private final PlanPromptBuilder planPromptBuilder;
    private final EvaluationPromptBuilder evaluationPromptBuilder;
    private final PlanParser planParser;
    private final EvaluationParser evaluationParser;
    private final DiagnosisParser diagnosisParser;
    private final SupervisorEvaluator evaluator;

    public SupervisorAgent(LlmClient llmClient) {
        this(new AgentScopeSupervisorRunner(llmClient));
    }

    public SupervisorAgent(AgentScopeSupervisorRunner supervisorRunner) {
        this.supervisorRunner = supervisorRunner;
        this.planPromptBuilder = new PlanPromptBuilder();
        this.evaluationPromptBuilder = new EvaluationPromptBuilder();
        this.planParser = new PlanParser();
        this.evaluationParser = new EvaluationParser();
        this.diagnosisParser = new DiagnosisParser();
        this.evaluator = new SupervisorEvaluator(supervisorRunner);
    }

    @Override
    public String name() {
        return "SupervisorAgent";
    }

    @Override
    public AgentOutput run(AgentContext context) {
        ReasoningState plan = plan(context);
        return AgentOutput.of("总控推理：" + plan.reasoningNote(), List.of(),
                plan.nextTasks().stream().map(ToolTask::targetAgent).toList());
    }

    public AgentOutput runWithPlan(ReasoningState plan) {
        return AgentOutput.of("总控推理：" + plan.reasoningNote(), List.of(),
                plan.nextTasks().stream().map(ToolTask::targetAgent).toList());
    }

    public ReasoningState plan(AgentContext context) {
        log.info("总控模型规划开始：taskId={} evidenceCount={}",
                context.task().id(), context.board().list(context.task().id()).size());
        String prompt = planPromptBuilder.build(context.input(),
                context.board().summary(context.task().id(), 4096).text());
        String raw = supervisorRunner.plan(planPromptBuilder.systemPrompt(), prompt, context);
        ReasoningState parsed = planParser.parse(raw);
        if (!parsed.nextTasks().isEmpty() || !parsed.hypotheses().isEmpty()) {
            log.info("总控模型规划解析完成：taskId={} hypotheses={} taskCount={}",
                    context.task().id(), parsed.hypotheses().size(), parsed.nextTasks().size());
            return parsed;
        }
        log.warn("总控模型规划为空或解析失败：taskId={} raw={}",
                context.task().id(), raw);
        return ReasoningState.of(
                List.of("模型计划解析失败，当前无法可靠决定下一步工具调用。"),
                List.of(),
                "模型未返回可解析计划"
        );
    }

    public HypothesisEvaluation evaluate(AgentContext context, String hypothesisId,
                                       String hypothesisText, List<ToolTask> executedTasks) {
        log.info("总控假设评估开始：taskId={} hypothesisId={} evidenceCount={}",
                context.task().id(), hypothesisId, context.board().list(context.task().id()).size());
        String prompt = evaluationPromptBuilder.build(hypothesisId, hypothesisText, executedTasks,
                context.input(), context.board().summary(context.task().id(), 6000).text());
        String raw = supervisorRunner.plan(evaluationPromptBuilder.systemPrompt(), prompt, context);
        return evaluationParser.parse(raw, hypothesisId);
    }

    /** @deprecated Use {@link #evaluate(AgentContext, String, String, List)} instead. */
    @Deprecated
    public HypothesisEvaluation evaluateHypothesis(AgentContext context, String hypothesisId,
                                                  String hypothesisText, List<ToolTask> executedTasks) {
        return evaluate(context, hypothesisId, hypothesisText, executedTasks);
    }

    public FinalDiagnosis diagnose(AgentContext context) {
        List<EvidenceItem> evidence = context.board().list(context.task().id());
        String summary = context.board().summary(context.task().id(), 6000).text();
        log.info("总控最终归因开始：taskId={} evidenceCount={}",
                context.task().id(), evidence.size());
        String systemPrompt = """
                你是 Java 生产故障诊断总控。请只基于 EvidenceBoard 证据摘要做最终归因。
                工具 Agent 的输出只是事实证据；最终根因、置信度和修复方向由你给出。
                不要把单个子 Agent 的本域结论直接当根因；必须说明不同领域证据如何共同支持或反驳假设。
                只输出 JSON，不要输出解释、Markdown 或代码块。
                """;
        String raw = supervisorRunner.diagnose(systemPrompt,
                "用户输入：\n" + context.input() + "\n\nEvidenceBoard：\n" + summary, context);
        FinalDiagnosis parsed = diagnosisParser.parse(raw, evidence);
        log.info("总控最终归因解析完成：taskId={} confidence={} rootCause={}",
                context.task().id(), parsed.confidence(), parsed.rootCause().length() > 50
                        ? parsed.rootCause().substring(0, 50) + "..." : parsed.rootCause());
        return parsed;
    }

    /**
     * 决定下一步行动：收敛 / 继续取证 / 换假设
     */
    public DecideResult decide(HypothesisEvaluation evaluation) {
        if (evaluation.stopReasoning()) {
            return DecideResult.CONVERGE;
        }
        if ("REFUTED".equals(evaluation.status())) {
            return DecideResult.NEXT_HYPOTHESIS;
        }
        if (evaluation.nextTasks().isEmpty()) {
            return DecideResult.NEXT_HYPOTHESIS;
        }
        return DecideResult.CONTINUE_COLLECT;
    }

    public enum DecideResult {
        CONVERGE,
        CONTINUE_COLLECT,
        NEXT_HYPOTHESIS
    }
}
