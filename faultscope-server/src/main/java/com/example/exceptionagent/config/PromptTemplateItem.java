package com.example.exceptionagent.config;

public record PromptTemplateItem(
        String templateKey,
        String title,
        String description,
        String resourcePath,
        String content
) {
}
