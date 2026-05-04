package com.example.exceptionagent.util;

import com.example.exceptionagent.model.ToolTask;
import java.util.*;

public class TaskDedup {
    private static final Set<String> STOP_WORDS = Set.of(
            "的", "了", "和", "及", "与", "或", "在", "中", "对", "于"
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
            if (sameAgent(candidateAnchors, existingAnchors, normalizedAgent) && hasOverlap(candidateAnchors, existingAnchors)) {
                return true;
            }
        }
        return false;
    }

    private boolean sameAgent(Set<String> candidateAnchors, Set<String> existingAnchors, String normalizedAgent) {
        // Check if the existing anchors contain the FULL agent name
        // normalizedAgent is like "log agent" or "code agent"
        if (existingAnchors.contains(normalizedAgent)) {
            return true;
        }
        // Also check combined form like "logagent"
        if (existingAnchors.contains(normalizedAgent.replace(" ", ""))) {
            return true;
        }
        return false;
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

    private boolean hasOverlap(Set<String> a, Set<String> b) {
        Set<String> intersection = new LinkedHashSet<>(a);
        intersection.retainAll(b);
        return intersection.size() >= 2;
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
                .replaceAll("[\\p{Punct}。、；：？！]+", " ")
                .replaceAll("\\s+", " ").trim();
    }
}