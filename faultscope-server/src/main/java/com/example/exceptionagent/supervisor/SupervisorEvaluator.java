package com.example.exceptionagent.supervisor;

import com.example.exceptionagent.evaluator.EvaluatorResult;
import com.example.exceptionagent.evaluator.EvidenceScoreResult;
import com.example.exceptionagent.evaluator.Relevance;
import com.example.exceptionagent.evaluator.EvidenceStrength;
import com.example.exceptionagent.model.EvidenceItem;
import com.example.exceptionagent.agentscope.AgentScopeSupervisorRunner;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.util.List;

public class SupervisorEvaluator {
    private static final Logger log = LoggerFactory.getLogger(SupervisorEvaluator.class);
    private final AgentScopeSupervisorRunner supervisorRunner;

    public SupervisorEvaluator(AgentScopeSupervisorRunner supervisorRunner) {
        this.supervisorRunner = supervisorRunner;
    }

    public EvaluatorResult evaluate(String hypothesisId, String hypothesisText,
                                   List<EvidenceItem> evidenceItems) {
        log.info("Evaluator 评估假设：hypothesisId={} evidenceCount={}", hypothesisId, evidenceItems.size());
        if (evidenceItems.isEmpty()) {
            return EvaluatorResult.insufficient(hypothesisId, "无证据支持");
        }
        List<EvidenceScoreResult> scores = scoreEvidence(evidenceItems);
        double avgScore = scores.stream()
                .mapToDouble(s -> scoreToDouble(s.relevance(), s.strength()))
                .average()
                .orElse(50);
        return EvaluatorResult.from(hypothesisId, scores, avgScore, null,
                "基于 " + scores.size() + " 条证据评估");
    }

    private List<EvidenceScoreResult> scoreEvidence(List<EvidenceItem> items) {
        return items.stream()
                .map(item -> EvidenceScoreResult.moderateIndirect(item.id(), item.summary()))
                .toList();
    }

    private double scoreToDouble(Relevance r, EvidenceStrength s) {
        double base = switch (r) {
            case DIRECT -> 90;
            case INDIRECT -> 60;
            case NEUTRAL -> 30;
            case CONTRADICT -> 0;
        };
        double modifier = switch (s) {
            case STRONG -> 1.0;
            case MODERATE -> 0.85;
            case WEAK -> 0.4;
        };
        return base * modifier;
    }
}