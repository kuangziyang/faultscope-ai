package com.example.exceptionagent.agentscope;

import com.example.exceptionagent.tool.CommandRunner;
import com.example.exceptionagent.tool.CommandResult;
import com.example.exceptionagent.tool.ContainerCliTool;
import com.example.exceptionagent.tool.JvmDiagnosticTool;
import com.example.exceptionagent.tool.KnowledgeSearchTool;
import com.example.exceptionagent.tool.LokiQueryTool;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import io.agentscope.core.tool.Toolkit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Set;

public final class FaultScopeToolkits {
    private static final Logger log = LoggerFactory.getLogger(FaultScopeToolkits.class);

    private FaultScopeToolkits() {
    }

    public static CodeToolkitHandle codeHandle(CommandRunner commandRunner, Path workDir) {
        Toolkit toolkit = new Toolkit();
        CodeTools tools = new CodeTools(commandRunner, workDir);
        toolkit.registerTool(tools);
        return new CodeToolkitHandle(toolkit, tools);
    }

    public record CodeToolkitHandle(Toolkit toolkit, CodeTools tools) {
    }

    public static Toolkit logs(LokiQueryTool tool, String taskText) {
        return logHandle(tool, taskText).toolkit();
    }

    public static LogToolkitHandle logHandle(LokiQueryTool tool, String taskText) {
        Toolkit toolkit = new Toolkit();
        LogTools tools = new LogTools(tool, taskText);
        toolkit.registerTool(tools);
        return new LogToolkitHandle(toolkit, tools);
    }

    public record LogToolkitHandle(Toolkit toolkit, LogTools tools) {
    }

    public static Toolkit database(ContainerCliTool tool) {
        Toolkit toolkit = new Toolkit();
        toolkit.registerTool(new DatabaseTools(tool));
        return toolkit;
    }

    public static Toolkit redis(ContainerCliTool tool) {
        Toolkit toolkit = new Toolkit();
        toolkit.registerTool(new RedisTools(tool));
        return toolkit;
    }

    public static Toolkit knowledge(KnowledgeSearchTool tool) {
        Toolkit toolkit = new Toolkit();
        toolkit.registerTool(new KnowledgeTools(tool));
        return toolkit;
    }

    public static Toolkit jvm(JvmDiagnosticTool tool) {
        Toolkit toolkit = new Toolkit();
        toolkit.registerTool(new JvmTools(tool));
        return toolkit;
    }

    public static class CodeTools {
        private static final Set<String> ALLOWED = Set.of("pwd", "find", "rg", "sed", "nl", "head", "tail", "ls", "cat");
        private final CommandRunner commandRunner;
        private final Path workDir;
        private CommandResult lastResult;

        CodeTools(CommandRunner commandRunner, Path workDir) {
            this.commandRunner = commandRunner;
            this.workDir = workDir;
        }

        @Tool(name = "shell_readonly", description = "在代码目录执行只读命令。允许 pwd/find/rg/sed/nl/head/tail/ls/cat，用于搜索和查看代码。")
        public String shellReadonly(@ToolParam(name = "command", description = "命令数组，例如 [\"rg\",\"-n\",\"OrderService\",\"src\"]。") List<String> command) {
            if (command == null || command.isEmpty()) {
                this.lastResult = new CommandResult(2, "缺少命令");
                return lastResult.output();
            }
            if (workDir == null || !Files.exists(workDir)) {
                this.lastResult = new CommandResult(2, "代码目录未配置或不存在：" + workDir);
                return lastResult.output();
            }
            String executable = command.getFirst();
            if (!ALLOWED.contains(executable)) {
                this.lastResult = new CommandResult(2, "不允许的代码只读命令：" + executable);
                return lastResult.output();
            }
            log.info("代码只读命令开始：workDir={} command={}", workDir, command);
            CommandResult result = commandRunner.run(command, workDir, Duration.ofSeconds(20));
            log.info("代码只读命令完成：exitCode={} outputLength={}",
                    result.exitCode(), result.output() == null ? 0 : result.output().length());
            this.lastResult = result;
            return result.output();
        }

        public CommandResult lastResult() {
            return lastResult;
        }

        public Path workDir() {
            return workDir;
        }
    }

    public static class LogTools {
        private final LokiQueryTool tool;
        private final String taskText;
        private CommandResult lastResult;

        LogTools(LokiQueryTool tool, String taskText) {
            this.tool = tool;
            this.taskText = taskText;
        }

        @Tool(name = "loki_query", description = "查询真实 Loki 业务日志，支持多关键词和降级查询。")
        public String lokiQuery(@ToolParam(name = "queries", description = "日志关键词、logger、traceId、线程名或异常关键短语。") List<String> queries) {
            CommandResult result = tool.query(taskText, queries == null ? List.of() : queries);
            this.lastResult = result;
            return result.output();
        }

        public CommandResult lastResult() {
            return lastResult;
        }
    }

    public static class DatabaseTools {
        private final ContainerCliTool tool;

        DatabaseTools(ContainerCliTool tool) {
            this.tool = tool;
        }

        @Tool(name = "mysql_readonly", description = "通过真实 MySQL CLI 执行只读 SQL，例如 SELECT、SHOW、EXPLAIN。")
        public String mysqlReadonly(@ToolParam(name = "sql", description = "只读 SQL。") String sql) {
            return tool.mysql(sql == null ? "" : sql).output();
        }
    }

    public static class RedisTools {
        private final ContainerCliTool tool;

        RedisTools(ContainerCliTool tool) {
            this.tool = tool;
        }

        @Tool(name = "redis_readonly", description = "通过真实 redis-cli 执行只读诊断命令，例如 INFO、SLOWLOG GET、CLIENT LIST、MEMORY USAGE。")
        public String redisReadonly(@ToolParam(name = "command", description = "Redis 只读诊断命令。") String command) {
            return tool.redis((command == null ? "" : command).trim().split("\\s+")).output();
        }
    }

    public static class KnowledgeTools {
        private final KnowledgeSearchTool tool;

        KnowledgeTools(KnowledgeSearchTool tool) {
            this.tool = tool;
        }

        @Tool(name = "knowledge_search", description = "检索本地知识库、故障手册和历史案例。")
        public String knowledgeSearch(@ToolParam(name = "query", description = "知识库查询词。") String query) {
            return tool.search(query == null ? "" : query).output();
        }
    }

    public static class JvmTools {
        private final JvmDiagnosticTool tool;

        JvmTools(JvmDiagnosticTool tool) {
            this.tool = tool;
        }

        @Tool(name = "jvm_collect", description = "读取 MAT 摘要或执行 JVM jcmd histogram 取证。")
        public String jvmCollect() {
            return tool.collect().output();
        }
    }
}
