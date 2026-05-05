package com.example.exceptionagent.supervisor.prompt;

import com.example.exceptionagent.config.PromptTemplateService;
import com.example.exceptionagent.model.ToolTask;
import java.util.List;

public class EvaluationPromptBuilder {
    private final PromptTemplateService templateService;

    public EvaluationPromptBuilder() {
        this(new PromptTemplateService(null, new PromptTemplateLoader()));
    }

    public EvaluationPromptBuilder(PromptTemplateService templateService) {
        this.templateService = templateService;
    }

    public String build(String hypothesisId, String hypothesisText,
                       List<ToolTask> executedTasks, String input, String evidenceSummary) {
        return templateService.content("supervisor.evaluation.user", "prompts/supervisor-evaluation-user.txt").formatted(
                hypothesisId, hypothesisText, hypothesisId, hypothesisId,
                formatExecutedTasks(executedTasks), input, evidenceSummary);
    }

    public String systemPrompt() {
        return templateService.content("supervisor.evaluation.system", "prompts/supervisor-evaluation-system.txt");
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
