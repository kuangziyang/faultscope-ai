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

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Locale;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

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
        private static final Pattern SOURCE_LOCATION = Pattern.compile("([\\w$.-]+\\.(?:java|kt|xml|ya?ml|properties|txt|md))(?::(\\d+))?");
        private final CommandRunner commandRunner;
        private final Path workDir;
        private CommandResult lastResult;
        private String lastToolCall = "";
        private final List<String> history = new ArrayList<>();

        CodeTools(CommandRunner commandRunner, Path workDir) {
            this.commandRunner = commandRunner;
            this.workDir = workDir;
        }

        @Tool(name = "shell_readonly", description = "在代码目录执行只读命令。允许 pwd/find/rg/sed/nl/head/tail/ls/cat，用于搜索和查看代码。")
        public String shellReadonly(@ToolParam(name = "command", description = "命令数组，例如 [\"rg\",\"-n\",\"OrderService\",\"src\"]。") List<String> command) {
            if (command == null || command.isEmpty()) {
                this.lastResult = new CommandResult(2, "缺少命令");
                this.lastToolCall = "shell_readonly command=[]";
                recordHistory();
                return lastResult.output();
            }
            if (workDir == null || !Files.exists(workDir)) {
                this.lastResult = new CommandResult(2, "代码目录未配置或不存在：" + workDir);
                this.lastToolCall = "shell_readonly command=" + command;
                recordHistory();
                return lastResult.output();
            }
            String executable = command.getFirst();
            if (!ALLOWED.contains(executable)) {
                this.lastResult = new CommandResult(2, "不允许的代码只读命令：" + executable);
                this.lastToolCall = "shell_readonly command=" + command;
                recordHistory();
                return lastResult.output();
            }
            log.info("代码只读命令开始：workDir={} command={}", workDir, command);
            CommandResult result = commandRunner.run(command, workDir, Duration.ofSeconds(20));
            log.info("代码只读命令完成：exitCode={} outputLength={}",
                    result.exitCode(), result.output() == null ? 0 : result.output().length());
            this.lastResult = result;
            this.lastToolCall = "shell_readonly command=" + command;
            recordHistory();
            return result.output();
        }

        @Tool(name = "code_search", description = "在代码目录中按文件名、类名、方法名、API 或关键字符串搜索代码；自动扫描子目录并返回文件:行号片段。")
        public String codeSearch(@ToolParam(name = "query", description = "文件名、类名、方法名、API、关键字符串，支持 OrderService.java:32。") String query) {
            if (workDir == null || !Files.exists(workDir)) {
                this.lastResult = new CommandResult(2, "代码目录未配置或不存在：" + workDir);
                this.lastToolCall = "code_search query=" + (query == null ? "" : query.strip());
                recordHistory();
                return lastResult.output();
            }
            String normalized = query == null ? "" : query.strip();
            if (normalized.isBlank()) {
                this.lastResult = new CommandResult(2, "缺少代码搜索 query");
                this.lastToolCall = "code_search query=";
                recordHistory();
                return lastResult.output();
            }
            try {
                String output = searchCode(normalized);
                this.lastResult = new CommandResult(output.isBlank() ? 1 : 0,
                        output.isBlank() ? "未找到匹配代码：" + normalized : output);
                this.lastToolCall = "code_search query=" + normalized;
                recordHistory();
                return lastResult.output();
            } catch (IOException e) {
                this.lastResult = new CommandResult(127, "代码搜索失败：" + e.getMessage());
                this.lastToolCall = "code_search query=" + normalized;
                recordHistory();
                return lastResult.output();
            }
        }

        @Tool(name = "read_file", description = "读取代码目录中的文件片段；path 可以是相对路径或文件名，line 可选。")
        public String readFile(@ToolParam(name = "path", description = "相对路径或文件名，例如 src/main/java/A.java 或 A.java。") String path,
                               @ToolParam(name = "line", description = "可选行号；小于等于 0 时读取文件开头。") int line) {
            if (workDir == null || !Files.exists(workDir)) {
                this.lastResult = new CommandResult(2, "代码目录未配置或不存在：" + workDir);
                this.lastToolCall = "read_file path=" + (path == null ? "" : path.strip()) + " line=" + line;
                recordHistory();
                return lastResult.output();
            }
            if (path == null || path.isBlank()) {
                this.lastResult = new CommandResult(2, "缺少文件路径");
                this.lastToolCall = "read_file path= line=" + line;
                recordHistory();
                return lastResult.output();
            }
            try {
                Path file = resolveCodeFile(path.strip());
                if (file == null) {
                    this.lastResult = new CommandResult(1, "未找到文件：" + path);
                    this.lastToolCall = "read_file path=" + path + " line=" + line;
                    recordHistory();
                    return lastResult.output();
                }
                int targetLine = line <= 0 ? 1 : line;
                String output = snippet(file, targetLine, line <= 0 ? 30 : 20);
                this.lastResult = new CommandResult(0, output);
                this.lastToolCall = "read_file path=" + path.strip() + " line=" + line;
                recordHistory();
                return lastResult.output();
            } catch (IOException e) {
                this.lastResult = new CommandResult(127, "读取文件失败：" + e.getMessage());
                this.lastToolCall = "read_file path=" + path.strip() + " line=" + line;
                recordHistory();
                return lastResult.output();
            }
        }

        public CommandResult lastResult() {
            return lastResult;
        }

        public Path workDir() {
            return workDir;
        }

        public String lastToolCall() {
            return lastToolCall;
        }

        public String historyText() {
            return String.join("\n\n", history);
        }

        private void recordHistory() {
            String output = lastResult == null ? "" : lastResult.output();
            history.add("工具调用：" + lastToolCall + "\n工具输出：\n" + (output == null ? "" : output));
        }

        private String searchCode(String query) throws IOException {
            String targetedSnippet = classMethodSnippet(query);
            if (!targetedSnippet.isBlank()) {
                return targetedSnippet;
            }
            Matcher location = SOURCE_LOCATION.matcher(query);
            if (location.find()) {
                Path file = resolveCodeFile(location.group(1));
                if (file != null) {
                    int line = location.group(2) == null ? 1 : Integer.parseInt(location.group(2));
                    return snippet(file, line, location.group(2) == null ? 12 : 8);
                }
            }
            List<String> tokens = searchTokens(query);
            String lowerQuery = query.toLowerCase(Locale.ROOT);
            List<SearchHit> hits = new ArrayList<>();
            for (Path file : codeFiles()) {
                String relative = workDir.relativize(file).toString();
                if (relative.toLowerCase(Locale.ROOT).contains(lowerQuery)) {
                    hits.add(new SearchHit(relative, 1, "<file name match>"));
                }
                List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
                for (int i = 0; i < lines.size(); i++) {
                    String lowerLine = lines.get(i).toLowerCase(Locale.ROOT);
                    if (tokens.stream().anyMatch(lowerLine::contains)) {
                        hits.add(new SearchHit(relative, i + 1, lines.get(i).strip()));
                    }
                    if (hits.size() >= 12) {
                        return formatHits(hits);
                    }
                }
            }
            return formatHits(hits);
        }

        private String classMethodSnippet(String query) throws IOException {
            List<String> rawTokens = List.of(query.replaceAll("[\\[\\](),;:]+", " ").split("\\s+"));
            for (String rawToken : rawTokens) {
                String token = rawToken.strip();
                if (!token.matches("[A-Z][A-Za-z0-9_$]*(?:\\.java)?")) {
                    continue;
                }
                String className = token.endsWith(".java") ? token.substring(0, token.length() - 5) : token;
                Path file = resolveCodeFile(className + ".java");
                if (file == null) {
                    continue;
                }
                List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
                for (String methodCandidate : rawTokens) {
                    String method = methodCandidate.strip();
                    if (!method.matches("[a-zA-Z_$][A-Za-z0-9_$]*") || method.equals(className)) {
                        continue;
                    }
                    for (int index = 0; index < lines.size(); index++) {
                        if (lines.get(index).contains(method + "(")) {
                            return snippet(file, index + 1, 12);
                        }
                    }
                }
                return snippet(file, 1, 24);
            }
            return "";
        }

        private List<String> searchTokens(String query) {
            String cleaned = query.replaceAll("[\\[\\](),;:]+", " ");
            List<String> tokens = new ArrayList<>();
            for (String token : cleaned.split("\\s+|\\|")) {
                String normalized = token.strip().toLowerCase(Locale.ROOT);
                if (normalized.length() >= 3 && !normalized.endsWith(".java")) {
                    tokens.add(normalized);
                }
                if (token.endsWith(".java")) {
                    tokens.add(token.substring(0, token.length() - ".java".length()).toLowerCase(Locale.ROOT));
                }
            }
            return tokens.isEmpty() ? List.of(query.toLowerCase(Locale.ROOT)) : tokens;
        }

        private List<Path> codeFiles() throws IOException {
            try (Stream<Path> paths = Files.walk(workDir)) {
                return paths
                        .filter(Files::isRegularFile)
                        .filter(this::isSearchable)
                        .sorted(Comparator.comparing(path -> workDir.relativize(path).toString()))
                        .limit(2000)
                        .toList();
            }
        }

        private boolean isSearchable(Path path) {
            String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
            return name.endsWith(".java") || name.endsWith(".kt") || name.endsWith(".xml")
                    || name.endsWith(".yml") || name.endsWith(".yaml")
                    || name.endsWith(".properties") || name.endsWith(".md") || name.endsWith(".txt");
        }

        private Path resolveCodeFile(String value) throws IOException {
            Path direct = workDir.resolve(value).normalize();
            if (direct.startsWith(workDir) && Files.isRegularFile(direct)) {
                return direct;
            }
            String fileName = Path.of(value).getFileName().toString();
            try (Stream<Path> paths = Files.walk(workDir)) {
                return paths
                        .filter(Files::isRegularFile)
                        .filter(path -> path.getFileName().toString().equals(fileName))
                        .sorted(Comparator.comparing(path -> workDir.relativize(path).toString()))
                        .findFirst()
                        .orElse(null);
            }
        }

        private String snippet(Path file, int line, int radius) throws IOException {
            List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
            int start = Math.max(1, line - radius);
            int end = Math.min(lines.size(), line + radius);
            List<String> values = new ArrayList<>();
            String relative = workDir.relativize(file).toString();
            for (int current = start; current <= end; current++) {
                values.add(relative + ":" + current + ": " + lines.get(current - 1).stripTrailing());
            }
            return String.join("\n", values);
        }

        private String formatHits(List<SearchHit> hits) {
            return hits.stream()
                    .limit(12)
                    .map(hit -> hit.file() + ":" + hit.line() + ": " + hit.text())
                    .reduce((left, right) -> left + "\n" + right)
                    .orElse("");
        }

        private record SearchHit(String file, int line, String text) {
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
