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
        log.info("知识库经验检索开始：taskId={}", context.task().id());
        if (reActRunner != null) {
            return reActRunner.run(name(), "knowledge", "agentscope-knowledge-tool", """
                    可用工具 knowledge_search 查询本地知识库、故障手册和历史案例。
                    你是生成假设前的 LLM Wiki 经验检索 Agent，不做最终归因。
                    你需要检索相关知识卡片，并提炼常见候选原因、判断依据、需要补齐的信息、排查经验和反模式返回给 Supervisor。
                    你最多只能调用一次 knowledge_search；拿到结果后必须立即输出经验摘要。
                    """, FaultScopeToolkits.knowledge(knowledgeSearchTool), context);
        }
        String queryInput = toolTaskText(context);
        CommandResult result = knowledgeSearchTool.search(queryInput);
        log.info("知识库经验检索完成：taskId={} success={} outputLength={}",
                context.task().id(), result.success(), result.output() == null ? 0 : result.output().length());
        boolean hit = result.success() && result.output() != null && !result.output().contains("未命中关键词");
        String summary = summarizeKnowledgeResult(result.output(), hit);
        double confidence = hit ? 0.68 : 0.24;
        List<String> signals = hit
                ? java.util.Arrays.asList("pre_plan_knowledge", "knowledge_reference", "knowledge_card_hit")
                : java.util.Arrays.asList("pre_plan_knowledge", "knowledge_query_no_hit");
        String excerpt = summary != null && summary.length() > 500
                ? summary.substring(0, 500) + "..."
                : summary != null ? summary : "";
        EvidenceItem evidence = EvidenceItem.create(context.task().id(), name(), "knowledge-base", "knowledge",
                hit ? "NEUTRAL" : "INSUFFICIENT", List.<String>of(), List.<String>of(),
                hit ? "LLM Wiki 经验检索完成" : "LLM Wiki 经验检索未命中",
                summary,
                excerpt,
                signals, confidence);
        return AgentOutput.of(hit ? "知识库经验摘要已生成" : "知识库未命中可用经验", List.of(evidence), List.of());
    }

    private String summarizeKnowledgeResult(String output, boolean hit) {
        if (output == null || output.isBlank()) {
            return "命中卡片：未命中\n常见候选假设：无\n证据缺口：无\n建议取证路径：请总控基于用户输入自行判断\n判定标准：无\n反模式：不要把知识库未命中当成无常见原因";
        }
        if (!hit) {
            return "命中卡片：未命中\n"
                    + "常见候选假设：无\n"
                    + "证据缺口：无\n"
                    + "建议取证路径：请总控基于用户输入和 InputAgent 信号生成假设\n"
                    + "判定标准：知识库未命中不能支持或反驳任何根因\n"
                    + "反模式：不要把知识库未命中解释为问题不存在\n"
                    + "检索详情：" + output;
        }
        String text = output.length() > 2600 ? output.substring(0, 2600) + "..." : output;
        return """
                命中卡片：见下方 Wiki 摘要中的 db/file 标题与 tags
                常见候选假设：请优先参考"常见候选假设"字段，并拆成原子 H1/H2/H3
                证据缺口：请参考"证据缺口"字段，把任务绑定到可验证事实
                排查经验：请参考"排查步骤"字段，将具体对象交给对应事实 Agent 验证
                判定标准：请参考"判定标准"字段，区分现象证据、机制证据和根因证据
                反模式：请参考"反模式"字段，避免把常见原因直接当结论

                Wiki 摘要：
                %s
                """.formatted(text);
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
