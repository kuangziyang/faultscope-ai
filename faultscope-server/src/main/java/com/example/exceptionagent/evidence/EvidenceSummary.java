package com.example.exceptionagent.evidence;

import com.example.exceptionagent.model.EvidenceItem;

import java.util.List;

public record EvidenceSummary(List<EvidenceItem> items, String text) {
}
