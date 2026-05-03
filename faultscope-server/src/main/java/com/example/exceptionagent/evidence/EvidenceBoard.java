package com.example.exceptionagent.evidence;

import com.example.exceptionagent.model.EvidenceItem;

import java.util.List;

public interface EvidenceBoard {
    void append(EvidenceItem item);

    List<EvidenceItem> list(String taskId);

    EvidenceSummary summary(String taskId, int maxChars);
}
