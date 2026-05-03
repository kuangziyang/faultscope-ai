package com.example.exceptionagent.core;

import com.example.exceptionagent.model.AgentRun;
import com.example.exceptionagent.model.AnalysisReport;
import com.example.exceptionagent.model.AnalysisTask;
import com.example.exceptionagent.model.EvidenceItem;

import java.util.List;

public record AnalysisResult(
        AnalysisTask task,
        AnalysisReport report,
        List<EvidenceItem> evidence,
        List<AgentRun> agentRuns
) {
}
