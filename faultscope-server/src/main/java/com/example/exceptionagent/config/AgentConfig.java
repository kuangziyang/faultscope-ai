package com.example.exceptionagent.config;

import com.example.exceptionagent.agent.AgentRegistry;
import com.example.exceptionagent.agent.CodeAgent;
import com.example.exceptionagent.agent.DatabaseAgent;
import com.example.exceptionagent.agent.InputAgent;
import com.example.exceptionagent.agent.JvmOomAgent;
import com.example.exceptionagent.agent.KnowledgeAgent;
import com.example.exceptionagent.agent.LogAgent;
import com.example.exceptionagent.agent.RedisAgent;
import com.example.exceptionagent.agent.ReportAgent;
import com.example.exceptionagent.agent.SupervisorAgent;
import com.example.exceptionagent.agentscope.AgentScopeSupervisorRunner;
import com.example.exceptionagent.agentscope.ReActDomainAgentRunner;
import com.example.exceptionagent.llm.LlmClient;
import com.example.exceptionagent.tool.CodeSearchProperties;
import com.example.exceptionagent.tool.CommandRunner;
import com.example.exceptionagent.tool.CommandWhitelist;
import com.example.exceptionagent.tool.ContainerCliTool;
import com.example.exceptionagent.tool.JvmDiagnosticTool;
import com.example.exceptionagent.tool.JvmProperties;
import com.example.exceptionagent.tool.KnowledgeSearchTool;
import com.example.exceptionagent.tool.KnowledgeProperties;
import com.example.exceptionagent.tool.LokiProperties;
import com.example.exceptionagent.tool.LokiQueryTool;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties({
        CodeSearchProperties.class,
        LokiProperties.class,
        KnowledgeProperties.class,
        JvmProperties.class
})
public class AgentConfig {

    @Bean
    AgentRegistry agentRegistry(LlmClient llmClient, CommandRunner commandRunner, CodeSearchProperties codeSearchProperties,
                                ContainerCliTool containerCliTool, LokiQueryTool lokiQueryTool,
                                KnowledgeSearchTool knowledgeSearchTool, JvmDiagnosticTool jvmDiagnosticTool,
                                AgentCapabilityConfigService configService, PromptTemplateService promptTemplateService) {
        ReActDomainAgentRunner reActRunner = new ReActDomainAgentRunner(llmClient, configService, promptTemplateService);
        AgentScopeSupervisorRunner supervisorRunner = new AgentScopeSupervisorRunner(llmClient, configService);
        return new AgentRegistry(
                new InputAgent(),
                new SupervisorAgent(supervisorRunner, knowledgeSearchTool, promptTemplateService),
                new KnowledgeAgent(knowledgeSearchTool, reActRunner),
                new LogAgent(lokiQueryTool, reActRunner),
                new CodeAgent(commandRunner, codeSearchProperties, reActRunner, configService),
                new DatabaseAgent(containerCliTool, reActRunner),
                new RedisAgent(containerCliTool, reActRunner),
                new JvmOomAgent(jvmDiagnosticTool, reActRunner),
                new ReportAgent(llmClient)
        );
    }

    @Bean
    CommandWhitelist commandWhitelist() {
        return new CommandWhitelist();
    }
}
