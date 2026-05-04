package com.example.exceptionagent.agent;

import com.example.exceptionagent.model.EvidenceItem;
import com.example.exceptionagent.agentscope.FaultScopeToolkits;
import com.example.exceptionagent.agentscope.ReActDomainAgentRunner;
import com.example.exceptionagent.tool.KnowledgeSearchTool;
import com.example.exceptionagent.tool.CommandResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

public class KnowledgeAgent implements DiagnosisAgent {
    private static final Logger log = LoggerFactory.getLogger(KnowledgeAgent.class);
    private final KnowledgeSearchTool knowledgeSearchTool;
    private final ReActDomainAgentRunner reActRunner;

    public KnowledgeAgent(KnowledgeSearchTool knowledgeSearchTool) {
        this(knowledgeSearchTool, null);
    }

    public KnowledgeAgent(KnowledgeSearchTool knowledgeSearchTool, ReActDomainAgentRunner reActRunner) {
        this.knowledgeSearchTool = knowledgeSearchTool;
        this.reActRunner = reActRunner;
    }

    @Override
    public String name() {
        return "KnowledgeAgent";
    }

    @Override
    public AgentOutput run(AgentContext context) {
        log.info("知识库取证开始：taskId={}", context.task().id());
        if (reActRunner != null) {
            return reActRunner.run(name(), "knowledge", "agentscope-knowledge-tool", """
                    可用工具 knowledge_search 查询本地知识库、故障手册和历史案例。
                    你需要自己决定查询词如何拆分和补充。
                    """, FaultScopeToolkits.knowledge(knowledgeSearchTool), context);
        }
        String queryInput = toolTaskText(context);
        CommandResult result = knowledgeSearchTool.search(queryInput);
        log.info("知识库取证完成：taskId={} success={} outputLength={}",
                context.task().id(), result.success(), result.output() == null ? 0 : result.output().length());
        String summary = result.output();
        EvidenceItem evidence = EvidenceItem.create(context.task().id(), name(), "knowledge-base", "knowledge",
                result.success() ? "真实知识库检索完成" : "真实知识库检索失败", summary,
                result.success() ? List.of("knowledge_reference") : List.of("knowledge_query_failed"),
                result.success() ? 0.62 : 0.18);
        return AgentOutput.of(result.success() ? "知识库检索完成" : "知识库检索失败", List.of(evidence), List.of());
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
}
