package com.example.exceptionagent.knowledge;

import java.util.Optional;

public interface KnowledgeGraph {
    Optional<HypothesisTemplate> match(ExtractedSignals signals);
    Optional<HypothesisTemplate> matchParent(ExtractedSignals signals);
    FallbackLayer getFallbackLayer(ExtractedSignals signals);
}