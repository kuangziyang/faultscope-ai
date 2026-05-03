package com.example.exceptionagent.evidence;

import com.example.exceptionagent.model.EvidenceItem;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class InMemoryEvidenceBoardTest {

    @Test
    void appendsEvidenceAndBuildsTruncatedSummary() {
        InMemoryEvidenceBoard board = new InMemoryEvidenceBoard();
        String taskId = "task-1";

        board.append(EvidenceItem.create(taskId, "LogAgent", "logcli", "log",
                "OOM before export request", "x".repeat(20_000), List.of("oom", "export"), 0.9));
        board.append(EvidenceItem.create(taskId, "DatabaseAgent", "mysql", "database",
                "Export query returned 2300000 rows", "select count(*) result", List.of("large_result_set"), 0.84));

        EvidenceSummary summary = board.summary(taskId, 1024);

        assertThat(summary.items()).hasSize(2);
        assertThat(summary.text()).contains("OOM before export request");
        assertThat(summary.text()).contains("Export query returned 2300000 rows");
        assertThat(summary.text().length()).isLessThanOrEqualTo(1024);
    }
}
