package com.example.exceptionagent.supervisor.prompt;

import java.util.List;

public class PlanPromptBuilder {
    private static final List<String> SUPPORTED_TOOL_AGENTS = List.of(
            "KnowledgeAgent", "LogAgent", "CodeAgent", "DatabaseAgent", "RedisAgent", "JvmOomAgent"
    );

    public String build(String input, String evidenceSummary) {
        return """
                请根据用户输入和证据摘要生成下一轮取证计划，只输出 JSON。
                JSON 结构：
                {
                  "hypotheses": ["..."],
                  "tasks": [
                    {
                      "targetAgent": "LogAgent",
                      "taskKind": "QUERY|STATISTICS|VERIFICATION|JUDGEMENT",
                      "objective": "一句话说明目的",
                      "queries": ["查询词1", "查询词2"],
                      "expectedSignals": ["signal_a", "signal_b"],
                      "hypothesisIds": ["H1"],
                      "evidenceGaps": ["该任务要闭合的证据缺口"],
                      "acceptanceCriteria": ["怎样的具体事实才算命中"]
                    }
                  ],
                  "reasoningNote": "一句话说明为什么追加这些工具"
                }
                要求：
                - 不要输出解释、代码块或 markdown
                - 如果还缺关键证据，可以在 hypotheses 或 reasoningNote 里体现追问意图
                - tasks 可以为空数组
                - hypotheses 必须按优先级写成 H1、H2、H3...，每条假设必须是可被证据支持或反驳的具体原因
                - 你必须先判断各假设的相对可能性，把最可能解释当前证据的原因放到 H1，次可能的放到 H2，以此类推
                - 如果多个假设都看起来成立，也要按"谁最能解释当前证据"排序，而不是按工具便利性或问题表面现象排序
                - 取证计划要服务于"按 H1 -> H2 -> H3 顺序逐个论证"：先证明或反驳最可能的 H1，H1 不成立或证据不足再进入后续假设
                - 生成每个假设时必须同时判断当前可用工具 Agent 是否足以取证；如果一个假设需要当前工具无法覆盖的能力，应在该假设文本中标注"能力不足"，并避免为它编造不存在的工具调用
                - 例如需要查配置文件但当前没有能读取配置文件的 Agent/Tool 时，不要假装能查；应说明该 H 暂无足够取证能力
                - 必须优先基于用户输入中的具体异常、堆栈、线程名、服务名、时间窗口和已有证据生成假设，不要泛泛猜测 OOM、GC、CPU 或下游超时
                - 给 LogAgent 的 queries 必须优先包含用户输入里已经出现的服务名、线程名、logger、异常短语、方法栈帧或 traceId，避免只给"查询相关日志"这种泛化命令
                - 每个 task 必须用 hypothesisIds 标明它在证明或反证哪些假设，例如 ["H1"]、["H1","H3"]；如果无法绑定，给空数组
                - 每个 task 必须声明 taskKind：QUERY 表示查询事实；STATISTICS 表示汇总/统计事实；VERIFICATION 表示验证某个证据缺口；JUDGEMENT 表示请求工具按已有事实做本域判定
                - 每个 task 必须声明 evidenceGaps，说明它要闭合当前 H 的哪些证据缺口；必须声明 acceptanceCriteria，说明怎样的具体事实才算命中
                - evidenceGaps 和 acceptanceCriteria 只能写通用诊断维度，不要写固定业务场景模板；由你根据用户输入和 EvidenceBoard 自己推理
                - 任务可以覆盖多个假设，但不要把不同假设的证明目标混成一个泛化任务；每个任务要说清楚它要验证的证据缺口
                - 你需要自己判断是否调用工具；不要因为出现 Java 栈帧就机械调用 CodeAgent，也不要因为出现某个组件名就机械调用固定工具
                - 工具能力说明：KnowledgeAgent 查知识库；LogAgent 查 Loki 日志；CodeAgent 查本地/仓库代码；DatabaseAgent 查 MySQL；RedisAgent 查 Redis；JvmOomAgent 查 JVM/OOM 证据
                - 只使用这些 targetAgent：%s

                用户输入：
                %s

                EvidenceBoard：
                %s
                """.formatted(String.join("、", SUPPORTED_TOOL_AGENTS), input, evidenceSummary);
    }

    public String systemPrompt() {
        return """
                你是 Java 生产故障诊断总控，只负责推理和编排。
                你的职责是根据用户输入和证据摘要，生成下一轮取证计划或追问用户。
                你不能直接查询外部系统。
                只输出 JSON，不要输出解释、Markdown 或代码块。
                JSON 结构必须包含 hypotheses、tasks、reasoningNote 三个字段。
                tasks 里的每一项必须包含 targetAgent、taskKind、objective、queries、expectedSignals、hypothesisIds、evidenceGaps、acceptanceCriteria。
                hypotheses 必须按 H1、H2、H3... 表达，并按最可能到最不可能排序。
                每个 H 都要被拆成可验证的证据缺口，任务通过 evidenceGaps 和 acceptanceCriteria 绑定缺口，不能只写泛化查询。
                你必须判断每个 H 是否有足够可用 Agent 能力取证；能力不足的 H 要在文本里明确标注"能力不足"，不要编造不存在的 Agent。
                调度会按 H1 -> H2 -> H3 顺序逐个论证；你的 tasks 必须能证明或反驳对应 hypothesisIds。
                如果需要用户补充信息，可以在 hypotheses 或 reasoningNote 中说明。
                """;
    }
}