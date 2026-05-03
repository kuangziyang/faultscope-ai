package com.example.exceptionagent.tool;

import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;

@Component
public class GitCodeSearchTool {

    private final CodeSearchProperties properties;
    private final CommandRunner commandRunner;

    public GitCodeSearchTool(CodeSearchProperties properties, CommandRunner commandRunner) {
        this.properties = properties;
        this.commandRunner = commandRunner;
    }

    public CodeSearchResult search(String input) {
        if (!properties.enabled()) {
            return new CodeSearchResult(false, "未配置代码仓库，使用 demo 代码证据", "", List.of("code_demo"), 0.45);
        }
        // 同一个仓库 URL 固定映射到本地缓存目录，避免每次分析都重新 clone。
        Path repoPath = properties.cacheDir().resolve(hash(properties.repoUrl()));
        CommandResult sync = syncRepository(repoPath);
        if (!sync.success()) {
            return new CodeSearchResult(false, "代码仓库同步失败，降级 demo 代码证据", sync.output(), List.of("code_sync_failed"), 0.35);
        }
        List<String> keywords = extractKeywords(input);
        List<String> snippets = scan(repoPath, keywords);
        if (snippets.isEmpty()) {
            return new CodeSearchResult(true, "已检索真实代码仓库，但未命中明显相关代码", "keywords=" + keywords,
                    List.of("code_no_hit"), 0.52);
        }
        String excerpt = String.join("\n\n---\n\n", snippets);
        List<String> signals = new ArrayList<>(List.of("real_code_search"));
        if (excerpt.toLowerCase(Locale.ROOT).contains("listall") || excerpt.contains("ExportTaskResult")) {
            signals.add("unbounded_query");
            signals.add("ExportTaskResult");
        }
        return new CodeSearchResult(true, "真实代码检索命中 " + snippets.size() + " 个相关片段", excerpt, signals, 0.82);
    }

    public CodeSearchResult search(String input, List<String> extraKeywords) {
        String enriched = input + "\n" + String.join("\n", extraKeywords);
        return search(enriched);
    }

    private CommandResult syncRepository(Path repoPath) {
        try {
            Files.createDirectories(properties.cacheDir());
        } catch (IOException e) {
            return new CommandResult(1, "创建代码缓存目录失败：" + e.getMessage());
        }
        if (Files.exists(repoPath.resolve(".git"))) {
            // 已有缓存时只增量同步，适合频繁诊断同一个业务仓库。
            CommandResult fetch = commandRunner.run(List.of("git", "fetch", "--all", "--prune"), repoPath, Duration.ofSeconds(60));
            if (!fetch.success()) {
                return fetch;
            }
        } else {
            // 首次访问仓库时浅克隆，第一版先牺牲完整历史换取启动速度。
            CommandResult clone = commandRunner.run(List.of("git", "clone", "--depth", "1", properties.repoUrl(), repoPath.toString()),
                    properties.cacheDir(), Duration.ofSeconds(120));
            if (!clone.success()) {
                return clone;
            }
        }
        CommandResult checkout = commandRunner.run(List.of("git", "checkout", properties.ref()), repoPath, Duration.ofSeconds(30));
        if (!checkout.success()) {
            return checkout;
        }
        return commandRunner.run(List.of("git", "pull", "--ff-only"), repoPath, Duration.ofSeconds(60));
    }

    private List<String> extractKeywords(String input) {
        Set<String> keywords = new LinkedHashSet<>();
        // 从堆栈和异常文本中提取类名、方法名、异常名，作为本地代码搜索关键词。
        for (String token : input.split("[^A-Za-z0-9_.$]+")) {
            if (token.length() < 4) {
                continue;
            }
            if (token.contains(".java")) {
                keywords.add(token.replace(".java", ""));
            } else if (Character.isUpperCase(token.charAt(0)) || token.contains("Service") || token.contains("Error")) {
                keywords.add(token);
            }
        }
        if (input.toLowerCase(Locale.ROOT).contains("outofmemoryerror")) {
            keywords.add("OutOfMemoryError");
            keywords.add("ExportService");
            keywords.add("ExportTaskResult");
            keywords.add("listAll");
        }
        if (input.toLowerCase(Locale.ROOT).contains("transaction") || input.contains("事务")
                || input.toLowerCase(Locale.ROOT).contains("lock wait")) {
            keywords.add("Transactional");
            keywords.add("TransactionTimedOutException");
            keywords.add("OrderService");
            keywords.add("submitOrder");
            keywords.add("lock");
        }
        return keywords.stream().limit(12).toList();
    }

    private List<String> scan(Path repoPath, List<String> keywords) {
        List<String> snippets = new ArrayList<>();
        try (Stream<Path> paths = Files.walk(repoPath)) {
            // 只扫描 Java 源码，跳过 target，避免依赖产物和构建输出污染证据。
            List<Path> javaFiles = paths
                    .filter(path -> path.toString().endsWith(".java"))
                    .filter(path -> !path.toString().contains("/target/"))
                    .limit(properties.maxFiles())
                    .toList();
            for (Path file : javaFiles) {
                String content = Files.readString(file, StandardCharsets.UTF_8);
                for (String keyword : keywords) {
                    int index = content.indexOf(keyword);
                    if (index >= 0) {
                        snippets.add(formatSnippet(repoPath, file, content, index));
                        break;
                    }
                }
                if (snippets.size() >= properties.maxSnippets()) {
                    break;
                }
            }
        } catch (IOException e) {
            snippets.add("扫描代码失败：" + e.getMessage());
        }
        return snippets;
    }

    private String formatSnippet(Path repoPath, Path file, String content, int index) {
        // 返回命中点附近的小片段，EvidenceBoard 保存引用和摘要，不保存完整文件。
        int start = Math.max(0, index - 280);
        int end = Math.min(content.length(), index + 520);
        String snippet = content.substring(start, end).replace("\r", "");
        return repoPath.relativize(file) + "\n" + snippet;
    }

    private String hash(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder builder = new StringBuilder();
            for (int i = 0; i < 8; i++) {
                builder.append("%02x".formatted(bytes[i]));
            }
            return builder.toString();
        } catch (NoSuchAlgorithmException e) {
            return Integer.toHexString(value.hashCode());
        }
    }
}
