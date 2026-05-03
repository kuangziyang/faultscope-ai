package com.example.exceptionagent.core;

import com.example.exceptionagent.agent.AgentContext;
import com.example.exceptionagent.agent.AgentOutput;
import com.example.exceptionagent.agent.AgentRegistry;
import com.example.exceptionagent.agent.DiagnosisAgent;
import com.example.exceptionagent.evidence.EvidenceBoard;
import com.example.exceptionagent.model.AgentRun;
import com.example.exceptionagent.model.AnalysisReport;
import com.example.exceptionagent.model.AnalysisTask;
import com.example.exceptionagent.model.EvidenceItem;
import com.example.exceptionagent.model.FinalDiagnosis;
import com.example.exceptionagent.model.ReasoningState;
import com.example.exceptionagent.model.ToolTask;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

@Service
public class AnalysisService {

    private final EvidenceBoard evidenceBoard;
    private final AgentRegistry agentRegistry;
    private String lastReportAgentSummary = "";
    private FinalDiagnosis lastDiagnosis;

    public AnalysisService(EvidenceBoard evidenceBoard, AgentRegistry agentRegistry) {
        this.evidenceBoard = evidenceBoard;
        this.agentRegistry = agentRegistry;
    }

    public AnalysisResult analyze(String input) {
        AnalysisTask task = AnalysisTask.created(input);
        List<AgentRun> runs = new ArrayList<>();
        AgentContext context = new AgentContext(task, input, evidenceBoard);

        // 先把用户输入压缩成结构化信号，后续 Agent 都围绕这些信号取证。
        task = task.withStatus(TaskStatus.INPUT_PARSED);
        runAgent(agentRegistry.inputAgent(), context, runs);

        // 总控只读取 EvidenceBoard 摘要，让模型决定第一轮要查哪些领域。
        task = task.withStatus(TaskStatus.PLANNING);
        context = new AgentContext(task, input, evidenceBoard);
        runAgent(agentRegistry.supervisorAgent(), context, runs);
        ReasoningState plan = agentRegistry.supervisorAgent().plan(context);

        // 第一轮取证保持小预算，避免一次性把日志、代码、数据库信息全部塞进上下文。
        task = task.withStatus(TaskStatus.COLLECTING_EVIDENCE);
        context = new AgentContext(task, input, evidenceBoard);
        for (ToolTask toolTask : firstN(plan.nextTasks(), 4)) {
            runToolTask(toolTask, task, input, runs);
        }

        // 第二轮由总控基于证据板摘要追加取证，例如 OOM 指向导出对象时再查代码/DB/Redis。
        task = task.withStatus(TaskStatus.REASONING);
        context = new AgentContext(task, input, evidenceBoard);
        for (ToolTask toolTask : firstN(agentRegistry.supervisorAgent().followupTasks(context), 3)) {
            runToolTask(toolTask, task, input, runs);
        }
        lastDiagnosis = agentRegistry.supervisorAgent().diagnose(context);

        task = task.withStatus(TaskStatus.REPORTING);
        context = new AgentContext(task, input, evidenceBoard);
        AgentOutput reportOutput = runAgent(agentRegistry.reportAgent(), context, runs);
        lastReportAgentSummary = reportOutput.summary();

        AnalysisReport report = buildReport(task.id());
        task = task.withStatus(TaskStatus.COMPLETED);
        return new AnalysisResult(task, report, evidenceBoard.list(task.id()), runs);
    }

    private void runToolTask(ToolTask toolTask, AnalysisTask task, String input, List<AgentRun> runs) {
        DiagnosisAgent agent = agentRegistry.get(toolTask.targetAgent());
        if (agent == null) {
            runs.add(AgentRun.ok(toolTask.targetAgent(), "跳过未知工具 Agent：" + toolTask.objective()));
            return;
        }
        AgentContext context = new AgentContext(task, input, evidenceBoard, toolTask);
        runAgent(agent, context, runs);
    }

    private AgentOutput runAgent(DiagnosisAgent agent, AgentContext context, List<AgentRun> runs) {
        AgentOutput output = agent.run(context);
        // 工具 Agent 不直接改最终结论，只把证据包写入 EvidenceBoard。
        for (EvidenceItem item : output.evidence()) {
            evidenceBoard.append(item);
        }
        runs.add(AgentRun.ok(agent.name(), output.summary()));
        return output;
    }

    private AnalysisReport buildReport(String taskId) {
        String llmText = lastReportAgentSummary.replaceFirst("^报告已生成：", "");
        if (lastDiagnosis != null) {
            List<String> suggestions = new ArrayList<>(lastDiagnosis.repairSuggestions());
            suggestions.add("总控推理摘要：" + lastDiagnosis.reasoningNote());
            suggestions.add("报告生成摘要：" + llmText);
            return new AnalysisReport(
                    lastDiagnosis.rootCause(),
                    lastDiagnosis.confidence(),
                    lastDiagnosis.evidenceChain(),
                    suggestions
            );
        }
        List<String> chain = evidenceBoard.list(taskId).stream()
                .map(item -> item.sourceAgent() + "：" + item.summary())
                .toList();
        return new AnalysisReport(
                "当前证据不足以确认单一根因。",
                0.35,
                chain,
                List.of("补充完整异常堆栈、traceId、服务名和发生时间窗口", "报告生成摘要：" + llmText)
        );
    }

    private <T> List<T> firstN(List<T> values, int n) {
        return values.stream().limit(Math.max(0, n)).toList();
    }
}
