package com.example.exceptionagent.core;

import com.example.exceptionagent.agent.AgentContext;
import com.example.exceptionagent.agent.AgentOutput;
import com.example.exceptionagent.agent.AgentRegistry;
import com.example.exceptionagent.agent.DiagnosisAgent;
import com.example.exceptionagent.evidence.InMemoryEvidenceBoard;
import com.example.exceptionagent.model.AnalysisTask;
import com.example.exceptionagent.model.EvidenceItem;
import com.example.exceptionagent.model.ToolTask;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

@Service
public class AgentDebugService {
    private static final Set<String> DEBUGGABLE_AGENTS = Set.of(
            "CodeAgent", "LogAgent", "DatabaseAgent", "RedisAgent", "JvmOomAgent", "KnowledgeAgent"
    );

    private final AgentRegistry agentRegistry;

    public AgentDebugService(AgentRegistry agentRegistry) {
        this.agentRegistry = agentRegistry;
    }

    public AgentDebugResult run(AgentDebugRequest request) {
        String targetAgent = request.targetAgent() == null ? "" : request.targetAgent().trim();
        if (!DEBUGGABLE_AGENTS.contains(targetAgent)) {
            throw new IllegalArgumentException("不支持调试该 Agent：" + targetAgent);
        }
        DiagnosisAgent agent = agentRegistry.get(targetAgent);
        if (agent == null) {
            throw new IllegalArgumentException("未找到 Agent：" + targetAgent);
        }

        AnalysisTask task = AnalysisTask.created(debugInput(request));
        InMemoryEvidenceBoard board = new InMemoryEvidenceBoard();
        ToolTask toolTask = ToolTask.of(
                targetAgent,
                request.taskKind(),
                request.objective(),
                safeList(request.queries()),
                safeList(request.expectedSignals()),
                safeList(request.hypothesisIds()).isEmpty() ? List.of("H_DEBUG") : safeList(request.hypothesisIds()),
                safeList(request.evidenceGaps()),
                safeList(request.acceptanceCriteria())
        );
        AgentContext context = new AgentContext(task, debugInput(request), board, toolTask);
        List<DebugTraceEvent> traces = new ArrayList<>();
        DebugTraceContext.start(traces);
        try {
            long startedAt = System.nanoTime();
            AgentOutput output = agent.run(context);
            List<EvidenceItem> evidence = output.evidence().stream()
                    .map(item -> item.withHypothesisIds(toolTask.hypothesisIds()))
                    .toList();
            traces.add(DebugTraceEvent.of(
                    "AGENT_DEBUG",
                    agent.name(),
                    toolTask.objective(),
                    debugAgentInput(toolTask),
                    debugAgentOutput(output),
                    Math.max(0, (System.nanoTime() - startedAt) / 1_000_000),
                    "SUCCESS",
                    ""
            ));
            return new AgentDebugResult(output.summary(), evidence, List.copyOf(traces));
        } finally {
            DebugTraceContext.clear();
        }
    }

    private String debugInput(AgentDebugRequest request) {
        String input = request.input() == null ? "" : request.input().trim();
        if (!input.isBlank()) {
            return input;
        }
        return request.objective() == null ? "" : request.objective();
    }

    private String debugAgentInput(ToolTask toolTask) {
        return """
                模拟总控下达的取证命令：
                agent=%s
                taskKind=%s
                objective=%s
                hypothesisIds=%s
                queries=%s
                expectedSignals=%s
                evidenceGaps=%s
                acceptanceCriteria=%s
                """.formatted(
                toolTask.targetAgent(),
                toolTask.taskKind(),
                toolTask.objective(),
                String.join(", ", toolTask.hypothesisIds()),
                String.join("\n", toolTask.queries()),
                String.join("\n", toolTask.expectedSignals()),
                String.join("\n", toolTask.evidenceGaps()),
                String.join("\n", toolTask.acceptanceCriteria())
        );
    }

    private String debugAgentOutput(AgentOutput output) {
        String evidence = output.evidence().stream()
                .map(item -> "- " + item.sourceAgent() + " / " + item.sourceTool()
                        + " / stance=" + item.stance()
                        + " / confidence=" + item.confidence()
                        + "\n  summary=" + item.summary()
                        + "\n  signals=" + String.join(", ", item.signals()))
                .reduce((left, right) -> left + "\n" + right)
                .orElse("无 EvidenceItem");
        return "AgentOutput.summary：\n" + output.summary() + "\n\nEvidence：\n" + evidence;
    }

    private List<String> safeList(List<String> values) {
        if (values == null) {
            return List.of();
        }
        return values.stream()
                .filter(value -> value != null && !value.isBlank())
                .map(String::trim)
                .toList();
    }

    public record AgentDebugRequest(
            String targetAgent,
            String taskKind,
            String objective,
            List<String> queries,
            List<String> expectedSignals,
            List<String> hypothesisIds,
            List<String> evidenceGaps,
            List<String> acceptanceCriteria,
            String input
    ) {
    }

    public record AgentDebugResult(
            String summary,
            List<EvidenceItem> evidence,
            List<DebugTraceEvent> debugTraces
    ) {
    }
}
