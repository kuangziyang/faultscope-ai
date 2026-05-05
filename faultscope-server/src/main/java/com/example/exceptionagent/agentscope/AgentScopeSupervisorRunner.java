package com.example.exceptionagent.agentscope;

import com.example.exceptionagent.agent.AgentContext;
import com.example.exceptionagent.config.AgentCapabilityConfigService;
import com.example.exceptionagent.llm.LlmClient;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.memory.InMemoryMemory;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.tool.Toolkit;

import java.util.Map;

public class AgentScopeSupervisorRunner {
    private final LlmClient llmClient;
    private final AgentCapabilityConfigService configService;

    public AgentScopeSupervisorRunner(LlmClient llmClient) {
        this(llmClient, null);
    }

    public AgentScopeSupervisorRunner(LlmClient llmClient, AgentCapabilityConfigService configService) {
        this.llmClient = llmClient;
        this.configService = configService;
    }

    public String plan(String systemPrompt, String userPrompt, AgentContext context) {
        return call(systemPrompt, userPrompt, "LLM_PLAN", "总控计划模型调用");
    }

    public String routeKnowledge(String systemPrompt, String userPrompt, AgentContext context) {
        return call(systemPrompt, userPrompt, "LLM_KNOWLEDGE_ROUTING", "总控知识检索路由模型调用");
    }

    public String diagnose(String systemPrompt, String userPrompt, AgentContext context) {
        return call(systemPrompt, userPrompt, "LLM_DIAGNOSIS", "总控最终归因模型调用");
    }

    private String call(String systemPrompt, String userPrompt, String tracePhase, String traceAction) {
        ReActAgent agent = ReActAgent.builder()
                .name("SupervisorAgent")
                .description("FaultScope 总控推理 Agent")
                .sysPrompt(supervisorPrompt(systemPrompt))
                .model(new FaultScopeLlmModel(modelName(), llmClient, "SupervisorAgent", tracePhase, traceAction))
                .toolkit(new Toolkit())
                .memory(new InMemoryMemory())
                .maxIters(maxIters())
                .build();
        Msg response = agent.call(Msg.builder()
                .name("AnalysisService")
                .role(MsgRole.USER)
                .content(TextBlock.builder().text(userPrompt).build())
                .build()).block();
        return response == null ? "" : response.getTextContent();
    }

    private String supervisorPrompt(String systemPrompt) {
        Map<String, String> config = configService == null ? Map.of() : configService.valuesFor("SupervisorAgent");
        return """
                %s

                运行约束：
                - 你是 AgentScope ReActAgent 创建的总控 Agent。
                - 工具 Agent 会由外层编排器按你的计划执行；你本轮只负责输出结构化决策。
                - 本段只说明运行环境；计划规则、输出格式和 Agent 能力边界以主系统提示词为准。

                Agent 配置：
                model=%s
                tools=%s
                mcpServers=%s
                skills=%s

                %s
                """.formatted(systemPrompt,
                modelName(),
                config.getOrDefault("tools", "[]"),
                config.getOrDefault("mcpServers", "[]"),
                config.getOrDefault("skills", "[]"),
                config.getOrDefault("systemPrompt", ""));
    }

    private int maxIters() {
        int configured = configService == null ? 2 : configService.intValue("SupervisorAgent", "maxToolSteps", 2);
        return Math.max(1, Math.min(configured, 8));
    }

    private String modelName() {
        if (configService == null) {
            return "faultscope-supervisor";
        }
        return configService.value("Model", "model", "faultscope-supervisor");
    }
}
