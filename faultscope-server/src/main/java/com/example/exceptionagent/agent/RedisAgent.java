package com.example.exceptionagent.agent;

import com.example.exceptionagent.model.EvidenceItem;
import com.example.exceptionagent.agentscope.FaultScopeToolkits;
import com.example.exceptionagent.agentscope.ReActDomainAgentRunner;
import com.example.exceptionagent.tool.CommandResult;
import com.example.exceptionagent.tool.ContainerCliTool;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

public class RedisAgent implements DiagnosisAgent {
    private static final Logger log = LoggerFactory.getLogger(RedisAgent.class);
    private final ContainerCliTool cliTool;
    private final ReActDomainAgentRunner reActRunner;

    public RedisAgent(ContainerCliTool cliTool) {
        this(cliTool, null);
    }

    public RedisAgent(ContainerCliTool cliTool, ReActDomainAgentRunner reActRunner) {
        this.cliTool = cliTool;
        this.reActRunner = reActRunner;
    }

    @Override
    public String name() {
        return "RedisAgent";
    }

    @Override
    public AgentOutput run(AgentContext context) {
        log.info("Redis 取证开始：taskId={} objective={}", context.task().id(), objective(context));
        if (reActRunner != null) {
            return reActRunner.run(name(), "redis", "agentscope-redis-tool", """
                    可用工具 redis_readonly 只能执行 Redis 只读诊断命令。
                    你的任务只有一个：证明 Redis 侧是否存在慢命令、内存压力、阻塞或连接异常这些事实。
                    你需要自己决定 INFO、SLOWLOG、CLIENT LIST、MEMORY 等怎么组合。
                    你不能根据 Redis 现象直接下跨域根因结论。
                    """, FaultScopeToolkits.redis(cliTool), context);
        }
        List<String> commands = context.toolTask() == null || context.toolTask().queries().isEmpty()
                ? defaultCommands()
                : context.toolTask().queries();
        List<CommandResult> results = commands.stream().map(this::runRedisCommand).toList();
        log.info("Redis 取证完成：taskId={} memorySuccess={} slowlogSuccess={}",
                context.task().id(), !results.isEmpty() && results.getFirst().success(),
                results.size() > 1 && results.get(1).success());
        if (!results.isEmpty() && results.getFirst().success()) {
            String output = formatCommandOutput(commands, results);
            EvidenceItem evidence = EvidenceItem.create(context.task().id(), name(), "redis-container-cli", "redis",
                    "NEUTRAL", List.<String>of(), List.<String>of(),
                    "真实 Redis CLI 查询完成，任务：" + objective(context),
                    output,
                    output.length() > 500 ? output.substring(0, 500) + "..." : output,
                    List.of("real_redis", "redis_memory", "redis_slowlog"), 0.78);
            return AgentOutput.of("真实 Redis 取证完成：" + objective(context), List.of(evidence), List.of());
        }
        String failedOutput = formatCommandOutput(commands, results);
        EvidenceItem evidence = EvidenceItem.create(context.task().id(), name(), "redis-cli", "redis",
                "INSUFFICIENT", List.<String>of(), List.<String>of(),
                "真实 Redis CLI 查询失败，任务：" + objective(context),
                failedOutput,
                failedOutput.length() > 500 ? failedOutput.substring(0, 500) + "..." : failedOutput,
                List.of("redis_query_failed"), 0.35);
        return AgentOutput.of("Redis 真实取证失败", List.of(evidence), List.of());
    }

    private String objective(AgentContext context) {
        return context.toolTask() == null ? "检查 Redis 状态" : context.toolTask().objective();
    }

    private List<String> defaultCommands() {
        return List.of("INFO memory", "SLOWLOG GET 10");
    }

    private CommandResult runRedisCommand(String command) {
        return cliTool.redis(command.trim().split("\\s+"));
    }

    private String formatCommandOutput(List<String> commands, List<CommandResult> results) {
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < results.size(); i++) {
            builder.append("$ ").append(commands.get(i)).append('\n').append(results.get(i).output()).append('\n');
        }
        return builder.toString();
    }

}
