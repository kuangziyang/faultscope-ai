package com.example.exceptionagent.api;

import com.example.exceptionagent.config.AgentCapabilityConfig;
import com.example.exceptionagent.config.AgentCapabilityConfigService;
import com.example.exceptionagent.config.SupervisorProperties;
import com.example.exceptionagent.tool.CodeSearchProperties;
import com.example.exceptionagent.tool.JvmProperties;
import com.example.exceptionagent.tool.KnowledgeProperties;
import com.example.exceptionagent.tool.LokiProperties;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/agent-configs")
public class AgentConfigController {
    private final AgentCapabilityConfigService configService;
    private final CodeSearchProperties codeSearchProperties;
    private final LokiProperties lokiProperties;
    private final KnowledgeProperties knowledgeProperties;
    private final JvmProperties jvmProperties;
    private final SupervisorProperties supervisorProperties;
    private final String mysqlContainer;
    private final String mysqlUser;
    private final String mysqlPassword;
    private final String redisContainer;
    private final String aiProvider;
    private final String aiBaseUrl;
    private final String aiApiKey;
    private final String aiModel;
    private final String aiEndpointPath;
    private final double aiTemperature;
    private final int aiMaxTokens;
    private final int aiTimeoutSeconds;
    private final String aiReasoningEffort;
    private final boolean aiDisableResponseStorage;

    public AgentConfigController(AgentCapabilityConfigService configService,
                                 CodeSearchProperties codeSearchProperties,
                                 LokiProperties lokiProperties,
                                 KnowledgeProperties knowledgeProperties,
                                 JvmProperties jvmProperties,
                                 SupervisorProperties supervisorProperties,
                                 @Value("${mysql.container-name:Mysql8}") String mysqlContainer,
                                 @Value("${mysql.user:root}") String mysqlUser,
                                 @Value("${mysql.password:root}") String mysqlPassword,
                                 @Value("${redis.container-name:Redis}") String redisContainer,
                                 @Value("${ai.provider:openai-compatible}") String aiProvider,
                                 @Value("${ai.base-url:}") String aiBaseUrl,
                                 @Value("${ai.api-key:}") String aiApiKey,
                                 @Value("${ai.model:qwen-plus}") String aiModel,
                                 @Value("${ai.endpoint-path:}") String aiEndpointPath,
                                 @Value("${ai.temperature:0.2}") double aiTemperature,
                                 @Value("${ai.max-tokens:4096}") int aiMaxTokens,
                                 @Value("${ai.timeout-seconds:120}") int aiTimeoutSeconds,
                                 @Value("${ai.reasoning-effort:medium}") String aiReasoningEffort,
                                 @Value("${ai.disable-response-storage:false}") boolean aiDisableResponseStorage) {
        this.configService = configService;
        this.codeSearchProperties = codeSearchProperties;
        this.lokiProperties = lokiProperties;
        this.knowledgeProperties = knowledgeProperties;
        this.jvmProperties = jvmProperties;
        this.supervisorProperties = supervisorProperties;
        this.mysqlContainer = mysqlContainer;
        this.mysqlUser = mysqlUser;
        this.mysqlPassword = mysqlPassword;
        this.redisContainer = redisContainer;
        this.aiProvider = aiProvider;
        this.aiBaseUrl = aiBaseUrl;
        this.aiApiKey = aiApiKey;
        this.aiModel = aiModel;
        this.aiEndpointPath = aiEndpointPath;
        this.aiTemperature = aiTemperature;
        this.aiMaxTokens = aiMaxTokens;
        this.aiTimeoutSeconds = aiTimeoutSeconds;
        this.aiReasoningEffort = aiReasoningEffort;
        this.aiDisableResponseStorage = aiDisableResponseStorage;
    }

    @GetMapping
    public List<AgentConfigItem> list() {
        Map<String, AgentConfigItem> defaults = defaultItems();
        for (AgentCapabilityConfig saved : configService.list()) {
            String id = id(saved.agentName(), saved.key());
            AgentConfigItem current = defaults.get(id);
            defaults.put(id, new AgentConfigItem(
                    saved.agentName(),
                    saved.key(),
                    saved.value(),
                    current == null ? saved.description() : current.description(),
                    current != null && current.secret()
            ));
        }
        return new ArrayList<>(defaults.values());
    }

    @PutMapping
    public List<AgentConfigItem> save(@Valid @RequestBody SaveAgentConfigsRequest request) {
        configService.saveAll(request.items().stream()
                .map(item -> new AgentCapabilityConfig(item.agentName(), item.key(), item.value(), item.description()))
                .toList());
        return list();
    }

    private Map<String, AgentConfigItem> defaultItems() {
        Map<String, AgentConfigItem> items = new LinkedHashMap<>();
        add(items, "Model", "provider", aiProvider,
                "模型协议：openai-compatible、openai-responses 或 anthropic；GPT-5.5 使用 openai-responses", false);
        add(items, "Model", "baseUrl", aiBaseUrl,
                "模型服务 Base URL，例如 OpenAI、DashScope、MiniMax 或 Claude 的 API 地址", false);
        add(items, "Model", "apiKey", aiApiKey, "模型 API Key", true);
        add(items, "Model", "model", aiModel,
                "模型名，例如 gpt-4o、claude-3-5-sonnet-latest、qwen-max、abab6.5s-chat", false);
        add(items, "Model", "endpointPath", aiEndpointPath,
                "可选接口路径；openai-compatible 默认 /chat/completions，openai-responses 默认 /responses，anthropic 默认 /v1/messages", false);
        add(items, "Model", "temperature", String.valueOf(aiTemperature), "采样温度", false);
        add(items, "Model", "maxTokens", String.valueOf(aiMaxTokens), "最大输出 token 数", false);
        add(items, "Model", "timeoutSeconds", String.valueOf(aiTimeoutSeconds), "单次模型请求超时时间，单位秒", false);
        add(items, "Model", "reasoningEffort", aiReasoningEffort, "推理强度：low / medium / high / none", false);
        add(items, "Model", "disableResponseStorage", String.valueOf(aiDisableResponseStorage), "是否禁止响应存储", false);

        add(items, "SupervisorAgent", "maxReasoningRounds", String.valueOf(supervisorProperties.maxReasoningRounds()),
                "每个假设最大论证轮数；总控可在证据足够时提前结束当前假设或整个分析", false);
        addAgentRuntimeDefaults(items, "SupervisorAgent",
                "[]",
                "[]",
                "[\"fault-diagnosis-orchestration\", \"evidence-synthesis\"]");

        add(items, "CodeAgent", "localPath", codeSearchProperties.localPath(), "本地代码根目录，优先级高于 Git repo URL", false);
        add(items, "CodeAgent", "repoUrl", codeSearchProperties.repoUrl(), "Git 仓库 URL；未配置 localPath 时生效", false);
        add(items, "CodeAgent", "ref", codeSearchProperties.ref(), "Git 分支、tag 或 commit", false);
        add(items, "CodeAgent", "cacheDir", codeSearchProperties.cacheDir().toString(), "Git 仓库本地缓存目录", false);
        add(items, "CodeAgent", "maxFiles", String.valueOf(codeSearchProperties.maxFiles()), "最大扫描 Java 文件数", false);
        add(items, "CodeAgent", "maxSnippets", String.valueOf(codeSearchProperties.maxSnippets()), "最大证据片段数", false);
        addAgentRuntimeDefaults(items, "CodeAgent",
                "[\"rg\", \"grep\", \"git\", \"read_file\"]",
                "[]",
                "[\"java-code-search\", \"stack-frame-source-location\"]");

        add(items, "LogAgent", "baseUrl", lokiProperties.baseUrl(), "Loki HTTP base URL", false);
        add(items, "LogAgent", "query", lokiProperties.query(), "默认 LogQL 查询", false);
        add(items, "LogAgent", "limit", String.valueOf(lokiProperties.limit()), "日志返回条数", false);
        add(items, "LogAgent", "lookbackHours", String.valueOf(lokiProperties.lookbackHours()), "Loki 查询回看小时数", false);
        addAgentRuntimeDefaults(items, "LogAgent",
                "[\"loki_query_range\", \"logcli\"]",
                "[]",
                "[\"logql-query-planning\", \"time-window-expansion\"]");

        add(items, "DatabaseAgent", "containerName", mysqlContainer, "MySQL Podman 容器名", false);
        add(items, "DatabaseAgent", "user", mysqlUser, "MySQL 用户名", false);
        add(items, "DatabaseAgent", "password", mysqlPassword, "MySQL 密码", true);
        addAgentRuntimeDefaults(items, "DatabaseAgent",
                "[\"mysql_cli\", \"podman_exec\"]",
                "[]",
                "[\"mysql-lock-analysis\", \"transaction-diagnostics\"]");

        add(items, "RedisAgent", "containerName", redisContainer, "Redis Podman 容器名", false);
        addAgentRuntimeDefaults(items, "RedisAgent",
                "[\"redis_cli\", \"podman_exec\"]",
                "[]",
                "[\"redis-memory\", \"redis-slowlog\"]");

        add(items, "KnowledgeAgent", "directory", knowledgeProperties.directory(), "知识库目录", false);
        add(items, "KnowledgeAgent", "maxFiles", String.valueOf(knowledgeProperties.maxFiles()), "最大读取文件数", false);
        add(items, "KnowledgeAgent", "maxBytes", String.valueOf(knowledgeProperties.maxBytes()), "最大读取字节数", false);
        addAgentRuntimeDefaults(items, "KnowledgeAgent",
                "[\"knowledge_file_search\", \"read_file\"]",
                "[]",
                "[\"java-troubleshooting-knowledge\"]");

        add(items, "JvmOomAgent", "matSummaryFile", jvmProperties.matSummaryFile(), "MAT 分析摘要文件路径", false);
        add(items, "JvmOomAgent", "jcmdPid", jvmProperties.jcmdPid(), "要执行 jcmd histogram 的 JVM PID", false);
        addAgentRuntimeDefaults(items, "JvmOomAgent",
                "[\"jcmd\", \"mat_summary_reader\"]",
                "[]",
                "[\"oom-analysis\", \"heap-histogram\"]");
        return items;
    }

    private void addAgentRuntimeDefaults(Map<String, AgentConfigItem> items,
                                         String agentName,
                                         String tools,
                                         String mcpServers,
                                         String skills) {
        add(items, agentName, "enabled", "true", "是否启用该 Agent", false);
        add(items, agentName, "maxToolSteps", "KnowledgeAgent".equals(agentName) ? "2" : "4",
                "单轮自主取证最多工具步数；KnowledgeAgent 会限制为一次知识检索加一次摘要输出", false);
        add(items, agentName, "systemPrompt", "", "可选；覆盖或补充该 Agent 的系统提示词", false);
        add(items, agentName, "tools", tools, "JSON 数组；该 Agent 可使用的 CLI、Tool 或内部工具名", false);
        add(items, agentName, "mcpServers", mcpServers, "JSON 数组；该 Agent 可连接的 MCP server 配置或名称", false);
        add(items, agentName, "skills", skills, "JSON 数组；该 Agent 可加载的 skills 能力名称", false);
    }

    private void add(Map<String, AgentConfigItem> items, String agentName, String key, String value, String description, boolean secret) {
        items.put(id(agentName, key), new AgentConfigItem(agentName, key, value == null ? "" : value, description, secret));
    }

    private String id(String agentName, String key) {
        return agentName + "." + key;
    }

    public record SaveAgentConfigsRequest(List<@Valid AgentConfigItem> items) {
    }

    public record AgentConfigItem(
            @NotBlank String agentName,
            @NotBlank String key,
            String value,
            String description,
            boolean secret
    ) {
    }
}
