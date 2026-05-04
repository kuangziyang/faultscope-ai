package com.example.exceptionagent.core;

import com.example.exceptionagent.model.AnalysisMessage;
import com.example.exceptionagent.model.AnalysisSession;

import java.util.List;

public record ConversationResult(
        AnalysisSession session,
        List<AnalysisMessage> messages,
        AnalysisResult analysis,
        boolean needsUserInput,
        String question
) {
}
