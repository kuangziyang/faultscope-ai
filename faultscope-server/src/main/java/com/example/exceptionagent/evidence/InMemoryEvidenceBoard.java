package com.example.exceptionagent.evidence;

import com.example.exceptionagent.model.EvidenceItem;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

@Component
public class InMemoryEvidenceBoard implements EvidenceBoard {

    // MVP 先用内存证据板；分布式部署时应替换为 MySQL/Redis-backed 实现。
    private final List<EvidenceItem> items = new CopyOnWriteArrayList<>();

    @Override
    public void append(EvidenceItem item) {
        items.add(item);
    }

    @Override
    public List<EvidenceItem> list(String taskId) {
        return items.stream()
                .filter(item -> item.taskId().equals(taskId))
                .sorted(Comparator.comparing(EvidenceItem::createdAt))
                .toList();
    }

    @Override
    public EvidenceSummary summary(String taskId, int maxChars) {
        List<EvidenceItem> taskItems = new ArrayList<>(list(taskId));
        StringBuilder builder = new StringBuilder();
        for (EvidenceItem item : taskItems) {
            // 给 LLM 的摘要保留产物类型和证据立场，避免把“执行记录”误判为“支持证据”。
            String line = "- [%s/%s/%s/%s] hypotheses=%s gaps=%s criteria=%s %s%s signals=%s confidence=%.2f%n"
                    .formatted(item.sourceAgent(), item.type(), item.artifactKind(), item.stance(),
                            item.hypothesisIds(), item.evidenceGaps(), item.acceptanceCriteria(), item.summary(),
                            compactExcerpt(item), item.signals(), item.confidence());
            if (builder.length() + line.length() > maxChars) {
                int remain = Math.max(0, maxChars - builder.length());
                builder.append(line, 0, Math.min(remain, line.length()));
                break;
            }
            builder.append(line);
        }
        return new EvidenceSummary(taskItems, builder.toString());
    }

    private String compactExcerpt(EvidenceItem item) {
        if (item.excerpt() == null || item.excerpt().isBlank()) {
            return "";
        }
        if (!"code".equals(item.type())) {
            return "";
        }
        String[] lines = item.excerpt().split("\\R");
        StringBuilder builder = new StringBuilder(" evidence=");
        int count = 0;
        for (String line : lines) {
            if (line.matches(".*\\.java:\\d+.*") || line.contains("getConnection") || line.contains("close()")) {
                if (count > 0) {
                    builder.append(" | ");
                }
                builder.append(line.strip());
                count++;
            }
            if (count >= 6 || builder.length() >= 900) {
                break;
            }
        }
        return count == 0 ? "" : builder.toString();
    }
}
