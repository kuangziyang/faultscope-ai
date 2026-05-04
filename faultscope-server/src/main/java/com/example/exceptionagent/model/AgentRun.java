package com.example.exceptionagent.model;

import java.time.Instant;
import java.util.List;

public record AgentRun(
        String agentName,
        String status,
        String summary,
        List<String> hypotheses,
        List<ToolTask> tasks,
        String reasoningNote,
        Instant createdAt
) {
    public static AgentRun ok(String agentName, String summary) {
        return new AgentRun(agentName, "COMPLETED", summary, List.of(), List.of(), "", Instant.now());
    }

    public static AgentRun supervisorPlan(String title, ReasoningState plan) {
        return new AgentRun("SupervisorAgent", "COMPLETED", title, List.copyOf(plan.hypotheses()),
                List.copyOf(plan.nextTasks()), plan.reasoningNote(), Instant.now());
    }

    public static AgentRun supervisorFollowup(int round, int maxRounds, List<ToolTask> tasks) {
        String summary = tasks.isEmpty()
                ? "第 " + round + "/" + maxRounds + " 轮论证：证据已足够，不追加工具调用"
                : "第 " + round + "/" + maxRounds + " 轮论证：追加取证";
        String reasoningNote = tasks.isEmpty()
                ? "总控判断当前证据已足够形成初步归因。"
                : "总控基于当前 EvidenceBoard 继续对未收敛假设补充证据。";
        return new AgentRun("SupervisorAgent", "COMPLETED", summary, List.of(), List.copyOf(tasks),
                reasoningNote, Instant.now());
    }

    public static AgentRun hypothesisEvaluation(HypothesisEvaluation evaluation) {
        String summary = evaluation.hypothesisId() + " 论证结果：" + evaluation.status()
                + "；置信度：" + Math.round(evaluation.confidence() * 100) + "%";
        return new AgentRun("SupervisorAgent", "COMPLETED", summary, List.of(evaluation.hypothesisId()),
                List.copyOf(evaluation.nextTasks()), evaluation.reasoningNote(), Instant.now());
    }

    public static AgentRun hypothesisSkipped(String hypothesisId, String reason) {
        return new AgentRun("SupervisorAgent", "SKIPPED",
                hypothesisId + " 论证结果：CAPABILITY_INSUFFICIENT；置信度：0%",
                List.of(hypothesisId), List.of(), reason, Instant.now());
    }

    public static AgentRun supervisorDiagnosis(FinalDiagnosis diagnosis) {
        String summary = "最终归因：" + diagnosis.rootCause()
                + "；置信度：" + Math.round(diagnosis.confidence() * 100) + "%";
        return new AgentRun("SupervisorAgent", "COMPLETED", summary, List.of(), List.of(),
                diagnosis.reasoningNote(), Instant.now());
    }
}
