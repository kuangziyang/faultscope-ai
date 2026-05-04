package com.example.exceptionagent.knowledge;

import java.util.List;
import java.util.Set;

public record HypothesisTemplate(
        String id,
        String hypothesis,
        Set<String> keywords,
        Set<String> parentIds,
        List<String> evidenceGaps,
        List<String> acceptanceCriteria
) {
    public boolean matches(ExtractedSignals signals) {
        long matchCount = signals.signals().stream()
                .filter(s -> keywords.stream().anyMatch(k -> s.toLowerCase().contains(k.toLowerCase())))
                .count();
        return matchCount >= Math.min(2, keywords.size());
    }
}