package com.example.exceptionagent.tool;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.nio.file.Path;

@ConfigurationProperties(prefix = "knowledge")
public record KnowledgeProperties(
        String directory,
        int maxFiles,
        int maxBytes
) {
    public KnowledgeProperties {
        if (maxFiles <= 0) {
            maxFiles = 20;
        }
        if (maxBytes <= 0) {
            maxBytes = 12000;
        }
    }

    public boolean enabled() {
        return directory != null && !directory.isBlank();
    }

    public Path resolvedDirectory() {
        return Path.of(directory);
    }
}
