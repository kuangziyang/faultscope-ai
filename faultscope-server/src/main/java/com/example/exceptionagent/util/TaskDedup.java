package com.example.exceptionagent.util;

import com.example.exceptionagent.model.ToolTask;
import java.util.*;

public class TaskDedup {
    private static final Set<String> STOP_WORDS = Set.of(
            "的", "了", "和", "及", "与", "或", "在", "中", "对", "于",
            "是否", "存在", "进一步", "确认", "检查", "查询", "检索", "方法", "逻辑", "机制"
    );

    public boolean isDuplicate(ToolTask candidate, Set<String> existingIntentKeys) {
        String intentKey = taskIntentKey(candidate);
        if (existingIntentKeys.contains(intentKey)) {
            return true;
        }
        Set<String> candidateAnchors = new LinkedHashSet<>(List.of(intentKey.split(" ")));
        String normalizedAgent = normalizeAgent(candidate.targetAgent());
        for (String existing : existingIntentKeys) {
            Set<String> existingAnchors = new LinkedHashSet<>(List.of(existing.split(" ")));
            // Only consider duplicate if same agent AND has overlapping anchors
            if (!sameAgent(candidateAnchors, existingAnchors, normalizedAgent)) {
                continue;
            }
            if (hasDifferentExplicitRound(candidateAnchors, existingAnchors)) {
                continue;
            }
            if (hasOverlap(candidateAnchors, existingAnchors, normalizedAgent)) {
                return true;
            }
        }
        return false;
    }

    private boolean sameAgent(Set<String> candidateAnchors, Set<String> existingAnchors, String normalizedAgent) {
        if (existingAnchors.contains(normalizedAgent)) {
            return true;
        }
        if (existingAnchors.contains(normalizedAgent.replace(" ", ""))) {
            return true;
        }
        Set<String> agentTokens = new LinkedHashSet<>(List.of(normalizedAgent.split(" ")));
        agentTokens.removeIf(String::isBlank);
        return !agentTokens.isEmpty()
                && candidateAnchors.containsAll(agentTokens)
                && existingAnchors.containsAll(agentTokens);
    }

    public String taskIntentKey(ToolTask task) {
        Set<String> anchors = new LinkedHashSet<>();
        anchors.add(normalizeAgent(task.targetAgent()));
        anchors.addAll(extractIntentAnchors(task.objective()));
        for (String query : task.queries()) {
            anchors.addAll(extractIntentAnchors(query));
        }
        anchors.removeIf(String::isBlank);
        List<String> ordered = new ArrayList<>(anchors);
        ordered.sort(String::compareTo);
        return String.join(" ", ordered);
    }

    private Set<String> extractIntentAnchors(String value) {
        Set<String> anchors = new LinkedHashSet<>();
        if (value == null || value.isBlank()) return anchors;
        String normalized = normalizeToken(splitCamelCase(value));
        if (normalized.isBlank()) return anchors;
        for (String token : normalized.split(" ")) {
            String cleaned = token.trim();
            if (cleaned.length() < 2) continue;
            if (STOP_WORDS.contains(cleaned)) continue;
            anchors.add(cleaned);
        }
        return anchors;
    }

    private boolean hasOverlap(Set<String> a, Set<String> b, String normalizedAgent) {
        Set<String> intersection = new LinkedHashSet<>(a);
        intersection.retainAll(b);
        for (String agentToken : normalizedAgent.split(" ")) {
            intersection.remove(agentToken);
        }
        intersection.remove(normalizedAgent);
        intersection.remove(normalizedAgent.replace(" ", ""));
        return intersection.size() >= 2;
    }

    private boolean hasDifferentExplicitRound(Set<String> candidateAnchors, Set<String> existingAnchors) {
        Set<String> candidateRounds = roundAnchors(candidateAnchors);
        Set<String> existingRounds = roundAnchors(existingAnchors);
        if (candidateRounds.isEmpty()) {
            return false;
        }
        if (existingRounds.isEmpty()) {
            return true;
        }
        Set<String> intersection = new LinkedHashSet<>(candidateRounds);
        intersection.retainAll(existingRounds);
        return intersection.isEmpty();
    }

    private Set<String> roundAnchors(Set<String> anchors) {
        Set<String> rounds = new LinkedHashSet<>();
        for (String anchor : anchors) {
            if (anchor.matches(".*round_?\\d+.*") || anchor.matches(".*第\\d+轮.*")) {
                rounds.add(anchor);
            }
        }
        return rounds;
    }

    private String normalizeAgent(String value) {
        if (value != null && value.matches("(?i)H\\d+")) {
            return value.toLowerCase();
        }
        return normalizeToken(splitCamelCase(value));
    }

    private String splitCamelCase(String value) {
        if (value == null) return "";
        // Keep compound identifiers with underscores intact (e.g., "round_1" stays as one token)
        // to avoid losing round-specific information during anchor extraction.
        // Only split on camelCase boundaries, not on digit transitions.
        return value.replaceAll("([a-z])([A-Z])", "$1 $2");
    }

    private String normalizeToken(String value) {
        if (value == null) return "";
        return value.toLowerCase()
                .replaceAll("[\\p{Punct}&&[^_]]+", " ")
                .replaceAll("[。、；：？！]+", " ")
                .replaceAll("\\s+", " ").trim();
    }
}
