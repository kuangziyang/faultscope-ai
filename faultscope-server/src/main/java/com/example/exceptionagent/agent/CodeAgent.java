package com.example.exceptionagent.agent;

import com.example.exceptionagent.model.EvidenceItem;
import com.example.exceptionagent.agentscope.FaultScopeToolkits;
import com.example.exceptionagent.agentscope.ReActDomainAgentRunner;
import com.example.exceptionagent.config.AgentCapabilityConfigService;
import com.example.exceptionagent.tool.CodeSearchProperties;
import com.example.exceptionagent.tool.CommandRunner;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.List;

public class CodeAgent implements DiagnosisAgent {
    private static final Logger log = LoggerFactory.getLogger(CodeAgent.class);
    private final CommandRunner commandRunner;
    private final CodeSearchProperties codeSearchProperties;
    private final ReActDomainAgentRunner reActRunner;
    private final AgentCapabilityConfigService configService;

    public CodeAgent(CommandRunner commandRunner, CodeSearchProperties codeSearchProperties, ReActDomainAgentRunner reActRunner) {
        this(commandRunner, codeSearchProperties, reActRunner, null);
    }

    public CodeAgent(CommandRunner commandRunner, CodeSearchProperties codeSearchProperties, ReActDomainAgentRunner reActRunner,
                     AgentCapabilityConfigService configService) {
        this.commandRunner = commandRunner;
        this.codeSearchProperties = codeSearchProperties;
        this.reActRunner = reActRunner;
        this.configService = configService;
    }

    @Override
    public String name() {
        return "CodeAgent";
    }

    @Override
    public AgentOutput run(AgentContext context) {
        log.info("代码取证开始：taskId={} objective={} queryCount={}",
                context.task().id(), objective(context),
                context.toolTask() == null ? 0 : context.toolTask().queries().size());
        if (reActRunner != null) {
            FaultScopeToolkits.CodeToolkitHandle codeToolkit = FaultScopeToolkits.codeHandle(commandRunner, codeWorkDir());
            return reActRunner.run(name(), "code", "agentscope-code-tool", """
                    你可以使用 AgentScope 暴露的代码只读工具在真实代码目录检索和查看代码。
                    你必须至少调用一次代码工具，不能只根据总控任务直接生成取证摘要。
                    你的任务只有一个：证明代码里是否存在当前假设需要的代码事实。
                    你需要自己决定如何搜索、阅读和追踪代码；工具调用只是手段，目标是拿到能支持、反驳或说明无法判断当前 H 的代码事实。
                    你不能只回答“找到文件”或“命中代码”；必须把命中的代码解释成能支持、反驳或无法判断当前 H 的本域代码事实。
                    你必须说明“怎么搜出来的”：列出使用的工具、核心查询词、命中的文件/方法/行号，以及为什么继续或停止搜索。
                    你必须对照 Supervisor 的 evidenceGaps 和 acceptanceCriteria 判断本域立场，但不要逐条复述评判标准。
                    如果首次命中只有文件名、方法签名、import、package 或无关片段，不能立刻结束；你应继续获取方法体、关键分支、资源释放路径或必要调用链，直到足以做本域判断，或说明具体缺失了哪类代码上下文。
                    如果工具只命中文件名、import、package、无关方法或上下文不足，必须判定为 INSUFFICIENT，不要把工具命中当成假设成立。
                    你不能根据日志直接推导最终根因，也不能替总控做跨域判断。
                    最终摘要必须短，不要复述完整代码片段。
                    输出格式：
                    - 取证结果：找到/未找到，以及一句话本域判断
                    - 本域立场：SUPPORTS / REFUTES / INSUFFICIENT / NEUTRAL（只能选一个）
                    - 检索过程：一句话说明使用了什么工具和命中了哪里
                    - 关键发现：1 到 5 条“文件:行号 + 代码行为”
                    - 未找到项：还缺什么代码事实
                    不要输出“评判标准满足情况”或“建议下一步”，下一步由 Supervisor 自行判断。
                    """, codeToolkit.toolkit(), context, codeToolkit.tools());
        }
        EvidenceItem evidence = EvidenceItem.create(context.task().id(), name(), "agentscope-shell-tool", "code",
                "INSUFFICIENT", List.<String>of(), List.<String>of(),
                objective(context),
                "代码只读工具未启用，任务：" + objective(context),
                "CodeAgent 需要 AgentScope ReAct runner 才能通过 shell_readonly 自主检索代码。",
                List.of("code_shell_not_available"), 0.25);
        return AgentOutput.of("真实代码检索失败：" + objective(context), List.of(evidence), List.of());
    }

    private String objective(AgentContext context) {
        return context.toolTask() == null ? "检索异常相关代码" : context.toolTask().objective();
    }

    private String toolTaskText(AgentContext context) {
        if (context.toolTask() == null) {
            return "";
        }
        return """
                objective=%s
                taskKind=%s
                queries=%s
                expectedSignals=%s
                evidenceGaps=%s
                acceptanceCriteria=%s
                """.formatted(context.toolTask().objective(), context.toolTask().taskKind(),
                context.toolTask().queries(), context.toolTask().expectedSignals(),
                context.toolTask().evidenceGaps(), context.toolTask().acceptanceCriteria());
    }

    private Path codeWorkDir() {
        String configuredLocalPath = configService == null
                ? ""
                : configService.value("CodeAgent", "localPath", "");
        if (configuredLocalPath != null && !configuredLocalPath.isBlank()) {
            Path path = Path.of(configuredLocalPath);
            log.info("CodeAgent 使用数据库配置代码目录：{}", path);
            return path;
        }
        if (codeSearchProperties != null && codeSearchProperties.hasLocalPath()) {
            Path path = codeSearchProperties.resolvedLocalPath();
            log.info("CodeAgent 使用 application.properties 代码目录：{}", path);
            return path;
        }
        return null;
    }

}
