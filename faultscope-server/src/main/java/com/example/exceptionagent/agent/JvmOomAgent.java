package com.example.exceptionagent.agent;

import com.example.exceptionagent.model.EvidenceItem;
import com.example.exceptionagent.tool.DemoToolGateway;

import java.util.List;

public class JvmOomAgent implements DiagnosisAgent {
    private final DemoToolGateway tools;

    public JvmOomAgent(DemoToolGateway tools) {
        this.tools = tools;
    }

    @Override
    public String name() {
        return "JvmOomAgent";
    }

    @Override
    public AgentOutput run(AgentContext context) {
        EvidenceItem evidence = EvidenceItem.create(context.task().id(), name(), "mat-summary", "jvm",
                "MAT/JVM 摘要取证完成，任务：" + objective(context), tools.mat(context.input()),
                List.of("oom", "large_object", "ExportTaskResult"), 0.91);
        return AgentOutput.of("JVM 取证完成：" + objective(context), List.of(evidence), List.of());
    }

    private String objective(AgentContext context) {
        return context.toolTask() == null ? "分析 JVM/OOM 摘要" : context.toolTask().objective();
    }
}
