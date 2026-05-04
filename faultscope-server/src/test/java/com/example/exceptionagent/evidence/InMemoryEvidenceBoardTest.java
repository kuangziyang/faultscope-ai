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
        assertThat(summary.text()).contains("WORK_LOG");
        assertThat(summary.text().length()).isLessThanOrEqualTo(1024);
    }

    @Test
    void summaryKeepsArtifactKindAndEvidenceStance() {
        InMemoryEvidenceBoard board = new InMemoryEvidenceBoard();
        String taskId = "task-2";

        board.append(EvidenceItem.create(taskId, "CodeAgent", "shell", "code",
                "EVIDENCE", "SUPPORTS", List.of("缺少代码事实"),
                List.of("返回文件和行号"), "检查代码", "命中具体代码事实",
                "OrderService.java:32", List.of("code_fact"), 0.86)
                .withHypothesisIds(List.of("H1")));

        EvidenceSummary summary = board.summary(taskId, 1024);

        assertThat(summary.text())
                .contains("EVIDENCE")
                .contains("SUPPORTS")
                .contains("缺少代码事实")
                .contains("返回文件和行号");
    }
}
