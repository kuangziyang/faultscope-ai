package com.example.exceptionagent.agent;

import com.example.exceptionagent.model.EvidenceItem;
import com.example.exceptionagent.agentscope.FaultScopeToolkits;
import com.example.exceptionagent.agentscope.ReActDomainAgentRunner;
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

    public CodeAgent(CommandRunner commandRunner, CodeSearchProperties codeSearchProperties, ReActDomainAgentRunner reActRunner) {
        this.commandRunner = commandRunner;
        this.codeSearchProperties = codeSearchProperties;
        this.reActRunner = reActRunner;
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
                    可用工具 shell_readonly 会在真实代码目录执行只读命令。
                    允许命令包括 pwd、find、rg、sed、nl、head、tail、ls、cat。
                    你必须至少调用一次 shell_readonly，不能只根据总控任务、用户输入或 EvidenceBoard 直接生成取证摘要。
                    你的任务只有一个：证明代码里是否存在当前假设需要的代码事实。
                    你需要自己决定先用 rg 查类、方法、调用方、资源释放 API 或配置类，再用 sed/nl 查看关键行附近代码。
                    你不能根据日志直接推导最终根因，也不能替总控做跨域判断。
                    最终摘要必须短，不要复述完整代码片段。
                    输出格式：
                    - 取证结果：找到/未找到，以及一句话结论
                    - 关键发现：文件:行号 + 代码事实
                    - 未找到项：一句话说明还缺什么证据
                    - 建议下一步：需要总控追加的取证方向
                    """, codeToolkit.toolkit(), context, codeToolkit.tools());
        }
        EvidenceItem evidence = EvidenceItem.create(context.task().id(), name(), "agentscope-shell-tool", "code",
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
        if (codeSearchProperties != null && codeSearchProperties.hasLocalPath()) {
            return codeSearchProperties.resolvedLocalPath();
        }
        return null;
    }

}
