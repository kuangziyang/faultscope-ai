package com.example.exceptionagent.tool;

import com.example.exceptionagent.config.AgentCapabilityConfigService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;

@Component
public class KnowledgeSearchTool {
    private final KnowledgeProperties properties;
    private final AgentCapabilityConfigService configService;

    public KnowledgeSearchTool(KnowledgeProperties properties) {
        this(properties, null);
    }

    @Autowired
    public KnowledgeSearchTool(KnowledgeProperties properties, @Nullable AgentCapabilityConfigService configService) {
        this.properties = properties;
        this.configService = configService;
    }

    public CommandResult search(String input) {
        KnowledgeProperties activeProperties = activeProperties();
        if (!activeProperties.enabled()) {
            return new CommandResult(2, "未配置知识库目录 knowledge.directory");
        }
        Path directory = activeProperties.resolvedDirectory();
        if (!Files.exists(directory)) {
            return new CommandResult(2, "知识库目录不存在：" + directory);
        }
        List<String> keywords = extractKeywords(input);
        List<String> hits = new ArrayList<>();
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
                    hits.add(directory.relativize(file) + "\n" + trim(content,
                            activeProperties.maxBytes() / Math.max(1, activeProperties.maxFiles())));
                }
            }
        } catch (IOException e) {
            return new CommandResult(1, "知识库读取失败：" + e.getMessage());
        }
        if (hits.isEmpty()) {
            return new CommandResult(0, "真实知识库已查询，但未命中关键词：" + keywords);
        }
        return new CommandResult(0, String.join("\n\n---\n\n", hits));
    }

    private List<String> extractKeywords(String input) {
        Set<String> keywords = new LinkedHashSet<>();
        for (String token : input.split("[^A-Za-z0-9_.$\\u4e00-\\u9fa5]+")) {
            if (token.length() >= 4) {
                keywords.add(token.toLowerCase(Locale.ROOT));
            }
        }
        return keywords.stream().limit(12).toList();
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
}
