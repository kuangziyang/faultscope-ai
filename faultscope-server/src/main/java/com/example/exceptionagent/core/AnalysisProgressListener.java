package com.example.exceptionagent.core;

@FunctionalInterface
public interface AnalysisProgressListener {
    void onProgress(AnalysisResult result);

    static AnalysisProgressListener noop() {
        return ignored -> {
        };
    }
}
