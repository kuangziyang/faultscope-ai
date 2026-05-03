package com.example.exceptionagent.model;

import java.util.List;

public record FinalDiagnosis(
        String rootCause,
        double confidence,
        List<String> evidenceChain,
        List<String> repairSuggestions,
        String reasoningNote
) {
    public static FinalDiagnosis of(String rootCause, double confidence, List<String> evidenceChain,
                                    List<String> repairSuggestions, String reasoningNote) {
        return new FinalDiagnosis(rootCause, confidence, List.copyOf(evidenceChain),
                List.copyOf(repairSuggestions), reasoningNote);
    }
}
