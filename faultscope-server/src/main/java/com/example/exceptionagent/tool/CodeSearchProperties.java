package com.example.exceptionagent.tool;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.nio.file.Path;

@ConfigurationProperties(prefix = "code-search")
public record CodeSearchProperties(
        String repoUrl,
        String ref,
        Path cacheDir,
        int maxFiles,
        int maxSnippets
) {
    public CodeSearchProperties {
        if (ref == null || ref.isBlank()) {
            ref = "main";
        }
        if (cacheDir == null) {
            cacheDir = Path.of(System.getProperty("user.home"), ".faultscope", "repos");
        }
        if (maxFiles <= 0) {
            maxFiles = 2000;
        }
        if (maxSnippets <= 0) {
            maxSnippets = 8;
        }
    }

    public boolean enabled() {
        return repoUrl != null && !repoUrl.isBlank();
    }
}
