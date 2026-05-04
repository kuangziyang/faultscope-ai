package com.example.exceptionagent.supervisor.prompt;

import com.example.exceptionagent.model.ToolTask;
import java.util.List;

public class EvaluationPromptBuilder {

    public String build(String hypothesisId, String hypothesisText,
                       List<ToolTask> executedTasks, String input, String evidenceSummary) {
        return """
                请只评估当前假设，不要评估其他假设，只输出 JSON。
                当前假设：%s %s

                JSON 结构：
                {
                  "hypothesisId": "%s",
                  "status": "SUPPORTED|REFUTED|INSUFFICIENT",
                  "confidence": 0.0,
                  "stopReasoning": false,
                  "nextTasks": [
                    {
                      "targetAgent": "CodeAgent",
                      "taskKind": "QUERY|STATISTICS|VERIFICATION|JUDGEMENT",
                      "objective": "继续证明或反证当前假设的一句话任务",
                      "queries": ["查询点"],
                      "expectedSignals": ["期望信号"],
                      "hypothesisIds": ["%s"],
                      "evidenceGaps": ["尚未闭合的证据缺口"],
                      "acceptanceCriteria": ["怎样的具体事实才算命中"]
                    }
                  ],
                  "reasoningNote": "说明当前假设哪些证据支持、哪些证据不足、为什么继续或停止"
                }
                规则：
                - 只能基于 EvidenceBoard 中与当前 hypothesisId 相关的证据做判断
                - 你要先列清当前 H 已有的支持证据、反驳证据和缺口，再决定 status
                - 必须逐项对照"当前假设已执行取证任务"的 evidenceGaps 和 acceptanceCriteria：工具执行成功不等于证据命中，只有取证结果满足 acceptanceCriteria 才能认为对应缺口闭合
                - 如果 H 需要的是统计或归纳结论，而现有任务只有原始查询结果，你应继续下达 STATISTICS 或 VERIFICATION 类型任务，而不是仅因查询执行成功就结案
                - 必须识别当前假设的关键证据缺口；只有关键证据被具体命中时，才能把该 H 标为 SUPPORTED 或设置 stopReasoning=true
                - 关键证据必须是具体事实，例如代码文件与行号、明确日志片段、具体 SQL/锁/事务状态、JVM dump/MAT 结论；只看到泛化摘要不算关键证据
                - 如果工具反馈包含未命中、失败、无结果、泛化摘要、code_no_hit、loki_query_failed、真实取证失败等信息，说明关键缺口仍未闭合，不能把该 H 标为 SUPPORTED
                - 如果关键证据未命中且追加任务会语义重复，应返回 status=INSUFFICIENT、nextTasks=[]，并在 reasoningNote 说明"证据不足但无新增取证缺口"，不能写成"无需进一步调查"
                - 在下达 nextTasks 前，必须先判断当前证据是否已经可以结案；如果可以，nextTasks 设为空，必要时 stopReasoning=true
                - 必须对照"当前假设已执行取证任务"，如果新任务只是同一取证意图的换一种说法，nextTasks 设为空，不要反复询问同一问题
                - 只有当新任务能补足一个尚未查过的明确证据缺口时，才允许下发 nextTasks
                - 如果当前假设已经被高置信支持，并且继续验证后续 H 对结论帮助不大，设置 stopReasoning=true
                - 如果当前假设被关键证据反驳，status=REFUTED，nextTasks 为空，让调度进入下一个假设
                - 如果当前假设证据不足但还有明确缺口，status=INSUFFICIENT，并给出只绑定当前 hypothesisId 的 nextTasks
                - 如果证据不足且已经没有值得继续查询的明确缺口，status=INSUFFICIENT，nextTasks 为空，让调度进入下一个假设
                - 不要把其他假设的证据混到当前假设里，不要输出 Markdown

                当前假设已执行取证任务：
                %s

                用户输入：
                %s

                EvidenceBoard：
                %s
                """.formatted(hypothesisId, hypothesisText, hypothesisId, hypothesisId,
                formatExecutedTasks(executedTasks), input, evidenceSummary);
    }

    public String systemPrompt() {
        return """
                你是 Java 生产故障诊断总控，只负责对单个假设做阶段性论证。
                你不能直接查询外部系统，只能基于 EvidenceBoard 和当前 hypothesisId 判断。
                只输出 JSON，不要输出解释、Markdown 或代码块。
                JSON 结构必须包含 hypothesisId、status、confidence、stopReasoning、nextTasks、reasoningNote。
                status 只能是 SUPPORTED、REFUTED、INSUFFICIENT。
                nextTasks 里的每一项必须包含 targetAgent、taskKind、objective、queries、expectedSignals、hypothesisIds、evidenceGaps、acceptanceCriteria。
                你必须先判断当前假设在所有候选假设里的相对可能性，但本轮只输出当前 hypothesisId 的阶段性结论。
                如果当前假设不是当前最可能候选，也要明确说明它为什么暂时排在后面。
                你必须先判断"是否已经可以结案"和"nextTasks 是否与历史取证任务语义重复"；重复任务不得输出。
                """;
    }

    private String formatExecutedTasks(List<ToolTask> tasks) {
        if (tasks == null || tasks.isEmpty()) {
            return "无";
        }
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < tasks.size(); i++) {
            ToolTask task = tasks.get(i);
            builder.append(i + 1)
                    .append(". agent=").append(task.targetAgent())
                    .append("; taskKind=").append(task.taskKind())
                    .append("; objective=").append(task.objective())
                    .append("; queries=").append(task.queries())
                    .append("; expectedSignals=").append(task.expectedSignals())
                    .append("; hypothesisIds=").append(task.hypothesisIds())
                    .append("; evidenceGaps=").append(task.evidenceGaps())
                    .append("; acceptanceCriteria=").append(task.acceptanceCriteria())
                    .append('\n');
        }
        return builder.toString();
    }
}