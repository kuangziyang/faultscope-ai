package com.example.exceptionagent.config;

public record KnowledgeDocument(
        Long id,
        String title,
        String tags,
        String summary,
        String symptoms,
        String mechanisms,
        String hypotheses,
        String evidenceGaps,
        String investigationSteps,
        String acceptanceCriteria,
        String antiPatterns,
        String content,
        boolean enabled
) {
    public String wikiText() {
        return """
                # %s
                tags=%s

                ## 摘要
                %s

                ## 典型现象
                %s

                ## 机制说明
                %s

                ## 常见候选假设
                %s

                ## 证据缺口
                %s

                ## 取证步骤
                %s

                ## 判定标准
                %s

                ## 反模式
                %s

                ## 补充说明
                %s
                """.formatted(
                nullToEmpty(title),
                nullToEmpty(tags),
                nullToEmpty(summary),
                nullToEmpty(symptoms),
                nullToEmpty(mechanisms),
                nullToEmpty(hypotheses),
                nullToEmpty(evidenceGaps),
                nullToEmpty(investigationSteps),
                nullToEmpty(acceptanceCriteria),
                nullToEmpty(antiPatterns),
                nullToEmpty(content)
        );
    }

    public KnowledgeDocument trimForSearchResult(int maxChars) {
        String trimmedContent = trim(content, Math.max(800, maxChars / 3));
        return new KnowledgeDocument(id, title, tags, trim(summary, 1200), trim(symptoms, 1200),
                trim(mechanisms, 1200), trim(hypotheses, 1600), trim(evidenceGaps, 1600),
                trim(investigationSteps, 2000), trim(acceptanceCriteria, 1600),
                trim(antiPatterns, 1200), trimmedContent, enabled);
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static String trim(String value, int max) {
        if (value == null || value.length() <= max) {
            return value;
        }
        return value.substring(0, max) + "...";
    }
}
