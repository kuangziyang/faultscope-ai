package com.example.exceptionagent.agent;

import com.example.exceptionagent.model.EvidenceItem;
import com.example.exceptionagent.tool.CommandResult;
import com.example.exceptionagent.tool.ContainerCliTool;
import com.example.exceptionagent.tool.DemoToolGateway;

import java.util.List;

public class RedisAgent implements DiagnosisAgent {
    private final DemoToolGateway tools;
    private final ContainerCliTool cliTool;

    public RedisAgent(DemoToolGateway tools, ContainerCliTool cliTool) {
        this.tools = tools;
        this.cliTool = cliTool;
    }

    @Override
    public String name() {
        return "RedisAgent";
    }

    @Override
    public AgentOutput run(AgentContext context) {
        CommandResult memory = cliTool.redis("INFO", "memory");
        CommandResult slowlog = cliTool.redis("SLOWLOG", "GET", "10");
        if (memory.success() && slowlog.success()) {
            EvidenceItem evidence = EvidenceItem.create(context.task().id(), name(), "redis-container-cli", "redis",
                    "真实 Redis CLI 查询完成，任务：" + objective(context), memory.output() + "\n" + slowlog.output(),
                    List.of("real_redis", "redis_memory", "redis_slowlog"), 0.78);
            return AgentOutput.of("真实 Redis 取证完成：" + objective(context), List.of(evidence), List.of());
        }
        EvidenceItem evidence = EvidenceItem.create(context.task().id(), name(), "redis-cli", "redis",
                "真实 Redis CLI 查询失败，任务：" + objective(context), memory.output() + "\n" + slowlog.output() + "\n" + tools.redis(context.input()),
                List.of("redis_query_failed"), 0.35);
        return AgentOutput.of("Redis 真实取证失败", List.of(evidence), List.of());
    }

    private String objective(AgentContext context) {
        return context.toolTask() == null ? "检查 Redis 状态" : context.toolTask().objective();
    }
}
