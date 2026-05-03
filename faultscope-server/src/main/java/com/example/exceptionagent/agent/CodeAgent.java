package com.example.exceptionagent.agent;

import com.example.exceptionagent.model.EvidenceItem;
import com.example.exceptionagent.tool.CodeSearchResult;
import com.example.exceptionagent.tool.DemoToolGateway;
import com.example.exceptionagent.tool.GitCodeSearchTool;

import java.util.List;

public class CodeAgent implements DiagnosisAgent {
    private final DemoToolGateway tools;
    private final GitCodeSearchTool gitCodeSearchTool;

    public CodeAgent(DemoToolGateway tools, GitCodeSearchTool gitCodeSearchTool) {
        this.tools = tools;
        this.gitCodeSearchTool = gitCodeSearchTool;
    }

    @Override
    public String name() {
        return "CodeAgent";
    }

    @Override
    public AgentOutput run(AgentContext context) {
        CodeSearchResult result = context.toolTask() == null
                ? gitCodeSearchTool.search(context.input())
                : gitCodeSearchTool.search(context.input(), context.toolTask().queries());
        if (result.real()) {
            EvidenceItem evidence = EvidenceItem.create(context.task().id(), name(), "git-local-search", "code",
                    result.summary() + "，任务：" + objective(context), result.excerpt(), result.signals(), result.confidence());
            return AgentOutput.of("真实代码检索完成：" + objective(context), List.of(evidence), List.of());
        }
        EvidenceItem evidence = EvidenceItem.create(context.task().id(), name(), "gitlab-search", "code",
                "代码检索未使用真实仓库或同步失败，任务：" + objective(context), tools.code(context.input()) + "\n" + result.excerpt(),
                List.of("unbounded_query", "ExportTaskResult"), 0.86);
        return AgentOutput.of("代码取证完成：" + objective(context), List.of(evidence), List.of());
    }

    private String objective(AgentContext context) {
        return context.toolTask() == null ? "检索异常相关代码" : context.toolTask().objective();
    }
}
