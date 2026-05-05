package com.example.exceptionagent.agent;

import com.example.exceptionagent.model.EvidenceItem;
import com.example.exceptionagent.agentscope.FaultScopeToolkits;
import com.example.exceptionagent.agentscope.ReActDomainAgentRunner;
import com.example.exceptionagent.tool.CommandResult;
import com.example.exceptionagent.tool.JvmDiagnosticTool;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

public class JvmOomAgent implements DiagnosisAgent {
    private static final Logger log = LoggerFactory.getLogger(JvmOomAgent.class);
    private final JvmDiagnosticTool jvmDiagnosticTool;
    private final ReActDomainAgentRunner reActRunner;

    public JvmOomAgent(JvmDiagnosticTool jvmDiagnosticTool) {
        this(jvmDiagnosticTool, null);
    }

    public JvmOomAgent(JvmDiagnosticTool jvmDiagnosticTool, ReActDomainAgentRunner reActRunner) {
        this.jvmDiagnosticTool = jvmDiagnosticTool;
        this.reActRunner = reActRunner;
    }

    @Override
    public String name() {
        return "JvmOomAgent";
    }

    @Override
    public AgentOutput run(AgentContext context) {
        log.info("JVM 取证开始：taskId={} objective={}", context.task().id(), objective(context));
        if (reActRunner != null) {
            return reActRunner.run(name(), "jvm", "agentscope-jvm-tool", """
                    可用工具 jvm_collect 读取 MAT 摘要或 JVM histogram。
                    你需要自己判断是否需要采集 JVM/MAT 证据。
                    """, FaultScopeToolkits.jvm(jvmDiagnosticTool), context);
        }
        CommandResult result = jvmDiagnosticTool.collect();
        log.info("JVM 取证完成：taskId={} success={} outputLength={}",
                context.task().id(), result.success(), result.output() == null ? 0 : result.output().length());
        boolean success = result.success();
        List<String> signals = success
                ? java.util.Arrays.asList("jvm_real_input")
                : java.util.Arrays.asList("jvm_query_failed");
        double confidence = success ? 0.75 : 0.25;
        String excerpt = result.output() != null && result.output().length() > 500
                ? result.output().substring(0, 500) + "..."
                : result.output() != null ? result.output() : "";
        EvidenceItem evidence = EvidenceItem.create(context.task().id(), name(), "mat-summary", "jvm",
                success ? "NEUTRAL" : "INSUFFICIENT", List.<String>of(), List.<String>of(),
                success ? "真实 JVM/MAT 取证完成" : "真实 JVM/MAT 取证失败",
                result.output(),
                excerpt,
                signals, confidence);
        return AgentOutput.of(result.success() ? "JVM 取证完成" : "JVM 取证失败", List.of(evidence), List.of());
    }

    private String objective(AgentContext context) {
        return context.toolTask() == null ? "分析 JVM/OOM 摘要" : context.toolTask().objective();
    }

}
