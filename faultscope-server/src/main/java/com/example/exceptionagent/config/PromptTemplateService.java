package com.example.exceptionagent.config;

import com.example.exceptionagent.supervisor.prompt.PromptTemplateLoader;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class PromptTemplateService {
    private final JdbcTemplate jdbcTemplate;
    private final PromptTemplateLoader loader;

    @Autowired
    public PromptTemplateService(JdbcTemplate jdbcTemplate) {
        this(jdbcTemplate, new PromptTemplateLoader());
    }

    public PromptTemplateService(@Nullable JdbcTemplate jdbcTemplate, PromptTemplateLoader loader) {
        this.jdbcTemplate = jdbcTemplate;
        this.loader = loader;
    }

    public String content(String templateKey, String resourcePath) {
        if (jdbcTemplate == null) {
            return loader.load(resourcePath);
        }
        List<String> values = jdbcTemplate.query("""
                        select content
                        from prompt_template
                        where template_key = ?
                        """,
                (rs, rowNum) -> rs.getString("content"),
                templateKey);
        if (!values.isEmpty() && values.getFirst() != null && !values.getFirst().isBlank()) {
            return values.getFirst();
        }
        return loader.load(resourcePath);
    }

    public String contentOrDefault(String templateKey, String resourcePath, String defaultContent) {
        if (jdbcTemplate == null) {
            return defaultContent;
        }
        List<String> values = jdbcTemplate.query("""
                        select content
                        from prompt_template
                        where template_key = ?
                        """,
                (rs, rowNum) -> rs.getString("content"),
                templateKey);
        if (!values.isEmpty() && values.getFirst() != null && !values.getFirst().isBlank()) {
            return values.getFirst();
        }
        return defaultContent;
    }

    public List<PromptTemplateItem> list() {
        Map<String, PromptTemplateItem> defaults = new LinkedHashMap<>();
        for (PromptTemplateDefinition definition : definitions()) {
            defaults.put(definition.templateKey(), new PromptTemplateItem(
                    definition.templateKey(),
                    definition.title(),
                    definition.description(),
                    definition.resourcePath(),
                    loader.load(definition.resourcePath())
            ));
        }
        if (jdbcTemplate != null) {
            for (Map<String, Object> row : jdbcTemplate.queryForList("""
                    select template_key, content
                    from prompt_template
                    """)) {
                String key = String.valueOf(row.get("template_key"));
                PromptTemplateItem current = defaults.get(key);
                if (current != null) {
                    defaults.put(key, new PromptTemplateItem(
                            current.templateKey(),
                            current.title(),
                            current.description(),
                            current.resourcePath(),
                            row.get("content") == null ? "" : String.valueOf(row.get("content"))
                    ));
                }
            }
        }
        return defaults.values().stream().toList();
    }

    public List<PromptTemplateItem> saveAll(List<PromptTemplateItem> items) {
        if (jdbcTemplate == null) {
            return list();
        }
        for (PromptTemplateItem item : items) {
            save(item);
        }
        return list();
    }

    private void save(PromptTemplateItem item) {
        Integer count = jdbcTemplate.queryForObject("""
                        select count(*)
                        from prompt_template
                        where template_key = ?
                        """,
                Integer.class, item.templateKey());
        if (count != null && count > 0) {
            jdbcTemplate.update("""
                            update prompt_template
                            set title = ?, description = ?, resource_path = ?, content = ?
                            where template_key = ?
                            """,
                    item.title(), item.description(), item.resourcePath(), item.content(), item.templateKey());
            return;
        }
        jdbcTemplate.update("""
                        insert into prompt_template(template_key, title, description, resource_path, content)
                        values (?, ?, ?, ?, ?)
                        """,
                item.templateKey(), item.title(), item.description(), item.resourcePath(), item.content());
    }

    private List<PromptTemplateDefinition> definitions() {
        return List.of(
                new PromptTemplateDefinition("supervisor.plan.system", "总控计划 System Prompt",
                        "生成假设与取证计划的稳定系统提示词", "prompts/supervisor-plan-system.txt"),
                new PromptTemplateDefinition("supervisor.plan.user", "总控计划 User Prompt",
                        "注入用户输入和 EvidenceBoard 的用户提示词，KnowledgeAgent 经验摘要通过 EvidenceBoard 传入", "prompts/supervisor-plan-user.txt"),
                new PromptTemplateDefinition("supervisor.knowledge.system", "总控知识路由 System Prompt",
                        "正式生成假设前，决定是否向 KnowledgeAgent 检索 LLM Wiki 经验", "prompts/supervisor-knowledge-system.txt"),
                new PromptTemplateDefinition("supervisor.knowledge.user", "总控知识路由 User Prompt",
                        "注入用户输入和 InputAgent 信号，生成知识检索任务", "prompts/supervisor-knowledge-user.txt"),
                new PromptTemplateDefinition("supervisor.evaluation.system", "假设评估 System Prompt",
                        "单个假设阶段性论证的系统提示词", "prompts/supervisor-evaluation-system.txt"),
                new PromptTemplateDefinition("supervisor.evaluation.user", "假设评估 User Prompt",
                        "注入当前假设、已执行任务和证据板的用户提示词", "prompts/supervisor-evaluation-user.txt"),
                new PromptTemplateDefinition("supervisor.diagnosis.system", "最终归因 System Prompt",
                        "最终根因归纳的系统提示词", "prompts/supervisor-diagnosis-system.txt"),
                new PromptTemplateDefinition("supervisor.diagnosis.user", "最终归因 User Prompt",
                        "注入用户输入和 EvidenceBoard 的最终归因用户提示词", "prompts/supervisor-diagnosis-user.txt"),
                new PromptTemplateDefinition("domain.common.system", "领域 Agent 通用 System Prompt",
                        "事实取证 Agent 共享的取证边界和输出格式", "prompts/domain-agents/common-system.txt"),
                new PromptTemplateDefinition("CodeAgent.system", "CodeAgent System Prompt",
                        "代码仓库取证 Agent 的工具使用与边界提示词", "prompts/domain-agents/code-system.txt"),
                new PromptTemplateDefinition("LogAgent.system", "LogAgent System Prompt",
                        "Loki 日志取证 Agent 的工具使用与边界提示词", "prompts/domain-agents/log-system.txt"),
                new PromptTemplateDefinition("DatabaseAgent.system", "DatabaseAgent System Prompt",
                        "MySQL 取证 Agent 的工具使用与边界提示词", "prompts/domain-agents/database-system.txt"),
                new PromptTemplateDefinition("RedisAgent.system", "RedisAgent System Prompt",
                        "Redis 取证 Agent 的工具使用与边界提示词", "prompts/domain-agents/redis-system.txt"),
                new PromptTemplateDefinition("JvmOomAgent.system", "JvmOomAgent System Prompt",
                        "JVM/OOM 取证 Agent 的工具使用与边界提示词", "prompts/domain-agents/jvm-system.txt"),
                new PromptTemplateDefinition("KnowledgeAgent.system", "KnowledgeAgent System Prompt",
                        "假设前知识经验检索 Agent 的工具使用与边界提示词", "prompts/domain-agents/knowledge-system.txt")
        );
    }

    private record PromptTemplateDefinition(String templateKey, String title, String description, String resourcePath) {
    }
}
