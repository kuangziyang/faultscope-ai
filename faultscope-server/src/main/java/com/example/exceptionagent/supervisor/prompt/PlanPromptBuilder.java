package com.example.exceptionagent.supervisor.prompt;

import com.example.exceptionagent.config.PromptTemplateService;
import java.util.List;

public class PlanPromptBuilder {
    private static final List<String> SUPPORTED_TOOL_AGENTS = List.of(
            "LogAgent", "CodeAgent", "DatabaseAgent", "RedisAgent", "JvmOomAgent"
    );
    private final PromptTemplateService templateService;

    public PlanPromptBuilder() {
        this(new PromptTemplateService(null, new PromptTemplateLoader()));
    }

    public PlanPromptBuilder(PromptTemplateService templateService) {
        this.templateService = templateService;
    }

    public String build(String input, String evidenceSummary) {
        return templateService.content("supervisor.plan.user", "prompts/supervisor-plan-user.txt")
                .formatted(input, evidenceSummary);
    }

    /** @deprecated KnowledgeAgent 经验摘要现在通过 EvidenceBoard 传入，不再使用独立 KnowledgeContext。 */
    @Deprecated
    public String build(String input, String evidenceSummary, String ignoredKnowledgeContext) {
        return build(input, evidenceSummary);
    }

    public String systemPrompt() {
        return templateService.content("supervisor.plan.system", "prompts/supervisor-plan-system.txt")
                .formatted(String.join("、", SUPPORTED_TOOL_AGENTS));
    }
}
