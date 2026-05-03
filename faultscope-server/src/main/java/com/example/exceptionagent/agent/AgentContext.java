package com.example.exceptionagent.agent;

import com.example.exceptionagent.evidence.EvidenceBoard;
import com.example.exceptionagent.model.AnalysisTask;
import com.example.exceptionagent.model.ToolTask;

public record AgentContext(AnalysisTask task, String input, EvidenceBoard board, ToolTask toolTask) {
    public AgentContext(AnalysisTask task, String input, EvidenceBoard board) {
        this(task, input, board, null);
    }
}
