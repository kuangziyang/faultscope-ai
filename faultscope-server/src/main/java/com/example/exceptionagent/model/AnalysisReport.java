package com.example.exceptionagent.model;

import java.util.List;

public record AnalysisReport(
        String rootCause,
        double confidence,
        List<String> evidenceChain,
        List<String> repairSuggestions,
        String reportSummary
) {
}
