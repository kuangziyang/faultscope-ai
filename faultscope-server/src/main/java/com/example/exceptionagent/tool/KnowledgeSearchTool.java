package com.example.exceptionagent.tool;

import com.example.exceptionagent.config.AgentCapabilityConfigService;
import com.example.exceptionagent.config.KnowledgeDocument;
import com.example.exceptionagent.config.KnowledgeDocumentService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

@Component
public class KnowledgeSearchTool {
    private final KnowledgeProperties properties;
    private final AgentCapabilityConfigService configService;
    private final KnowledgeDocumentService documentService;

    public KnowledgeSearchTool(KnowledgeProperties properties) {
        this(properties, null, null);
    }

    @Autowired
    public KnowledgeSearchTool(KnowledgeProperties properties, @Nullable AgentCapabilityConfigService configService,
                               @Nullable KnowledgeDocumentService documentService) {
        this.properties = properties;
        this.configService = configService;
        this.documentService = documentService;
    }

    public CommandResult search(String input) {
        KnowledgeProperties activeProperties = activeProperties();
        List<String> keywords = extractKeywords(input);
        List<String> hits = new ArrayList<>();
        if (documentService != null) {
            for (KnowledgeDocument document : documentService.search(keywords, activeProperties.maxFiles(), activeProperties.maxBytes())) {
                hits.add("db:" + document.title() + "\n" + document.wikiText());
            }
        }
        if (activeProperties.enabled()) {
            Path directory = activeProperties.resolvedDirectory();
            if (Files.exists(directory)) {
                try (Stream<Path> paths = Files.walk(directory)) {
                    List<Path> files = paths
                            .filter(Files::isRegularFile)
                            .filter(path -> path.toString().endsWith(".md") || path.toString().endsWith(".txt"))
                            .limit(activeProperties.maxFiles())
                            .toList();
                    for (Path file : files) {
                        String content = Files.readString(file, StandardCharsets.UTF_8);
                        String lower = content.toLowerCase(Locale.ROOT);
                        boolean matched = keywords.isEmpty() || keywords.stream().anyMatch(lower::contains);
                        if (matched) {
                            hits.add("file:" + directory.relativize(file) + "\n" + trim(content,
                                    activeProperties.maxBytes() / Math.max(1, activeProperties.maxFiles())));
                        }
                    }
                } catch (IOException e) {
                    return new CommandResult(1, "知识库读取失败：" + e.getMessage());
                }
            }
        }
        if (hits.isEmpty()) {
            return new CommandResult(0, "真实知识库已查询，但未命中关键词：" + keywords);
        }
        return new CommandResult(0, String.join("\n\n---\n\n", hits));
    }

    private List<String> extractKeywords(String input) {
        if (input == null || input.isBlank()) {
            return List.of();
        }
        Set<String> phrases = new LinkedHashSet<>();
        String lowerInput = input.toLowerCase(Locale.ROOT);
        for (String phrase : IMPORTANT_PHRASES) {
            if (lowerInput.contains(phrase)) {
                phrases.add(phrase);
            }
        }

        List<ScoredKeyword> scoredKeywords = new ArrayList<>();
        for (String token : input.split("[^A-Za-z0-9_.$\\u4e00-\\u9fa5]+")) {
            String normalized = normalizeToken(token);
            if (normalized.isEmpty()) {
                continue;
            }
            int score = scoreKeyword(normalized);
            if (score > 0) {
                scoredKeywords.add(new ScoredKeyword(normalized, score));
            }
        }

        Set<String> keywords = new LinkedHashSet<>(phrases);
        scoredKeywords.stream()
                .sorted(Comparator.comparingInt(ScoredKeyword::score).reversed()
                        .thenComparing(ScoredKeyword::keyword))
                .map(ScoredKeyword::keyword)
                .forEach(keywords::add);
        return keywords.stream().limit(24).toList();
    }

    private String normalizeToken(String token) {
        if (token == null) {
            return "";
        }
        String value = token.toLowerCase(Locale.ROOT);
        if (value.startsWith("com.") && value.length() > 80) {
            int lastDot = value.lastIndexOf('.');
            return lastDot >= 0 ? value.substring(lastDot + 1) : value;
        }
        return value;
    }

    private int scoreKeyword(String keyword) {
        if (keyword.length() < 4 && !SHORT_IMPORTANT_KEYWORDS.contains(keyword)) {
            return 0;
        }
        if (isNoise(keyword)) {
            return 0;
        }
        int score = 10;
        for (Map.Entry<String, Integer> entry : IMPORTANT_KEYWORD_WEIGHTS.entrySet()) {
            if (keyword.contains(entry.getKey())) {
                score += entry.getValue();
            }
        }
        if (keyword.contains(".") || keyword.contains("_")) {
            score += 8;
        }
        if (keyword.length() > 24) {
            score -= 4;
        }
        return score;
    }

    private boolean isNoise(String keyword) {
        if (keyword.matches("\\d+")) {
            return true;
        }
        if (keyword.matches("\\d{4}.*") || keyword.matches(".*\\d{6,}.*")) {
            return true;
        }
        return NOISE_KEYWORDS.contains(keyword);
    }

    private String trim(String value, int max) {
        return value.length() > max ? value.substring(0, max) + "..." : value;
    }

    private KnowledgeProperties activeProperties() {
        if (configService == null) {
            return properties;
        }
        return new KnowledgeProperties(
                configService.value("KnowledgeAgent", "directory", properties.directory()),
                configService.intValue("KnowledgeAgent", "maxFiles", properties.maxFiles()),
                configService.intValue("KnowledgeAgent", "maxBytes", properties.maxBytes())
        );
    }

    private record ScoredKeyword(String keyword, int score) {
    }

    private static final List<String> IMPORTANT_PHRASES = List.of(
            "abandon connection",
            "open stacktrace",
            "connection_pool_abandoned",
            "druiddatasource",
            "getconnection",
            "removeabandoned",
            "outofmemoryerror",
            "full gc",
            "slow query",
            "sockettimeoutexception"
    );

    private static final Set<String> SHORT_IMPORTANT_KEYWORDS = Set.of(
            "oom", "gc", "sql", "jvm"
    );

    private static final Map<String, Integer> IMPORTANT_KEYWORD_WEIGHTS = Map.ofEntries(
            Map.entry("abandon", 60),
            Map.entry("druid", 55),
            Map.entry("connection", 50),
            Map.entry("getconnection", 50),
            Map.entry("stacktrace", 35),
            Map.entry("sqlexception", 35),
            Map.entry("timeout", 32),
            Map.entry("leak", 32),
            Map.entry("close", 28),
            Map.entry("resource", 24),
            Map.entry("oom", 24),
            Map.entry("outofmemory", 24),
            Map.entry("full", 18),
            Map.entry("slow", 18),
            Map.entry("lock", 18),
            Map.entry("连接", 60),
            Map.entry("泄露", 45),
            Map.entry("未关闭", 45),
            Map.entry("超时", 30),
            Map.entry("资源", 26)
    );

    private static final Set<String> NOISE_KEYWORDS = Set.of(
            "用户输入",
            "evidenceboard",
            "error",
            "warn",
            "info",
            "debug",
            "trace",
            "at",
            "com",
            "java",
            "base",
            "root",
            "main",
            "thread",
            "service",
            "demo",
            "faultscope",
            "status",
            "success"
    );
}
