package com.example.exceptionagent.agent;

import com.example.exceptionagent.agentscope.AgentScopeSupervisorRunner;
import com.example.exceptionagent.config.PromptTemplateService;
import com.example.exceptionagent.llm.LlmClient;
import com.example.exceptionagent.model.*;
import com.example.exceptionagent.supervisor.prompt.*;
import com.example.exceptionagent.supervisor.*;
import com.example.exceptionagent.tool.KnowledgeSearchTool;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.util.List;
import java.util.Set;

public class SupervisorAgent implements DiagnosisAgent {
    private static final Logger log = LoggerFactory.getLogger(SupervisorAgent.class);
    private static final Set<String> SUPPORTED_TOOL_AGENTS = Set.of(
            "LogAgent", "CodeAgent", "DatabaseAgent", "RedisAgent", "JvmOomAgent"
    );

    private final AgentScopeSupervisorRunner supervisorRunner;
    private final PlanPromptBuilder planPromptBuilder;
    private final EvaluationPromptBuilder evaluationPromptBuilder;
    private final PlanParser planParser;
    private final EvaluationParser evaluationParser;
    private final DiagnosisParser diagnosisParser;
    private final SupervisorEvaluator evaluator;
    private final PromptTemplateService promptTemplateService;

    public SupervisorAgent(LlmClient llmClient) {
        this(new AgentScopeSupervisorRunner(llmClient));
    }

    public SupervisorAgent(AgentScopeSupervisorRunner supervisorRunner) {
        this(supervisorRunner, null, new PromptTemplateService(null, new PromptTemplateLoader()));
    }

    public SupervisorAgent(AgentScopeSupervisorRunner supervisorRunner, KnowledgeSearchTool knowledgeSearchTool) {
        this(supervisorRunner, knowledgeSearchTool, new PromptTemplateService(null, new PromptTemplateLoader()));
    }

    public SupervisorAgent(AgentScopeSupervisorRunner supervisorRunner, KnowledgeSearchTool knowledgeSearchTool,
                           PromptTemplateService promptTemplateService) {
        this.supervisorRunner = supervisorRunner;
        this.promptTemplateService = promptTemplateService;
        this.planPromptBuilder = new PlanPromptBuilder(promptTemplateService);
        this.evaluationPromptBuilder = new EvaluationPromptBuilder(promptTemplateService);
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
        String evidenceSummary = context.board().summary(context.task().id(), 4096).text();
        String prompt = planPromptBuilder.build(context.input(), evidenceSummary);
        String raw = supervisorRunner.plan(planPromptBuilder.systemPrompt(), prompt, context);
        ReasoningState parsed = planParser.parse(raw);
        parsed = filterUnsupportedToolAgents(context, parsed);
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

    public ReasoningState routeKnowledge(AgentContext context) {
        log.info("总控知识路由开始：taskId={} evidenceCount={}",
                context.task().id(), context.board().list(context.task().id()).size());
        String evidenceSummary = context.board().summary(context.task().id(), 4096).text();
        String systemPrompt = promptTemplateService.content("supervisor.knowledge.system", "prompts/supervisor-knowledge-system.txt");
        String userPrompt = promptTemplateService.content("supervisor.knowledge.user", "prompts/supervisor-knowledge-user.txt")
                .formatted(context.input(), evidenceSummary);
        String raw = supervisorRunner.routeKnowledge(systemPrompt, userPrompt, context);
        ReasoningState parsed = planParser.parse(raw);
        List<ToolTask> knowledgeTasks = parsed.nextTasks().stream()
                .filter(task -> "KnowledgeAgent".equals(task.targetAgent()))
                .toList();
        if (!knowledgeTasks.isEmpty() || !parsed.reasoningNote().startsWith("模型返回")) {
            log.info("总控知识路由完成：taskId={} taskCount={} note={}",
                    context.task().id(), knowledgeTasks.size(), trim(parsed.reasoningNote(), 120));
            return ReasoningState.of(List.of(), knowledgeTasks, parsed.reasoningNote());
        }
        log.warn("总控知识路由为空或解析失败：taskId={} raw={}", context.task().id(), raw);
        return ReasoningState.of(List.of(), List.of(defaultKnowledgeTask(context.input(), evidenceSummary)),
                "知识路由模型未返回可解析任务，使用通用知识检索任务。");
    }

    private ToolTask defaultKnowledgeTask(String input, String evidenceSummary) {
        return ToolTask.of(
                "KnowledgeAgent",
                "QUERY",
                "基于用户原始输入和 InputAgent 已提炼信号检索 LLM Wiki 诊断卡片，提炼可供总控生成根因假设的常见原因、证据缺口、取证路径、判定标准和反模式；不要做最终归因。",
                List.of(
                        "用户原始输入：\n" + (input == null ? "" : input),
                        "InputAgent 信号：\n" + evidenceSummary
                ),
                List.of("knowledge_card_hit", "common_hypotheses", "evidence_gaps", "investigation_steps", "acceptance_criteria", "anti_patterns"),
                List.of(),
                List.of("生成假设前需要参考的业界常见原因和诊断经验"),
                List.of("返回命中的知识卡片标题/标签；提炼常见候选假设、证据缺口、建议取证步骤、判定标准和反模式；仅作为总控参考，不能直接给最终根因")
        );
    }

    private String trim(String value, int maxLength) {
        if (value == null) {
            return "";
        }
        return value.length() <= maxLength ? value : value.substring(0, maxLength) + "...";
    }

    private ReasoningState filterUnsupportedToolAgents(AgentContext context, ReasoningState parsed) {
        List<ToolTask> supportedTasks = parsed.nextTasks().stream()
                .filter(task -> {
                    boolean supported = SUPPORTED_TOOL_AGENTS.contains(task.targetAgent());
                    if (!supported) {
                        log.warn("总控规划过滤未知 Agent：taskId={} targetAgent={} objective={}",
                                context.task().id(), task.targetAgent(), task.objective());
                    }
                    return supported;
                })
                .toList();
        if (supportedTasks.size() == parsed.nextTasks().size()) {
            return parsed;
        }
        String note = parsed.reasoningNote()
                + "；系统已过滤模型返回的未知 Agent，仅保留可用工具 Agent。";
        return ReasoningState.of(parsed.hypotheses(), supportedTasks, note);
    }

    public HypothesisEvaluation evaluate(AgentContext context, String hypothesisId,
                                       String hypothesisText, List<ToolTask> executedTasks) {
        log.info("总控假设评估开始：taskId={} hypothesisId={} evidenceCount={}",
                context.task().id(), hypothesisId, context.board().list(context.task().id()).size());
        String prompt = evaluationPromptBuilder.build(hypothesisId, hypothesisText, executedTasks,
                context.input(), context.board().summary(context.task().id(), 6000).text());
        String raw = supervisorRunner.plan(evaluationPromptBuilder.systemPrompt(), prompt, context);
        HypothesisEvaluation parsed = evaluationParser.parse(raw, hypothesisId);
        return guardEvaluationWithEvidence(context, parsed, hypothesisId);
    }

    private HypothesisEvaluation guardEvaluationWithEvidence(AgentContext context, HypothesisEvaluation evaluation,
                                                            String hypothesisId) {
        if (!"SUPPORTED".equals(evaluation.status())) {
            return evaluation;
        }
        List<EvidenceItem> relatedEvidence = context.board().list(context.task().id()).stream()
                .filter(item -> item.hypothesisIds().contains(hypothesisId))
                .toList();
        long supportCount = relatedEvidence.stream()
                .filter(item -> "SUPPORTS".equalsIgnoreCase(item.stance()))
                .count();
        if (supportCount > 0) {
            return evaluation;
        }
        log.warn("总控评估被证据门禁降级：taskId={} hypothesisId={} reason=no_supports_evidence",
                context.task().id(), hypothesisId);
        String note = evaluation.reasoningNote()
                + "；证据门禁：当前假设没有 stance=SUPPORTS 的根因证据，现有材料只能说明现象或背景，不能判定为已支持。";
        return HypothesisEvaluation.of(hypothesisId, "INSUFFICIENT",
                Math.min(evaluation.confidence(), 0.45), false, evaluation.nextTasks(), note);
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
        String systemPrompt = promptTemplateService.content("supervisor.diagnosis.system", "prompts/supervisor-diagnosis-system.txt");
        String raw = supervisorRunner.diagnose(systemPrompt,
                promptTemplateService.content("supervisor.diagnosis.user", "prompts/supervisor-diagnosis-user.txt")
                        .formatted(context.input(), summary), context);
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
