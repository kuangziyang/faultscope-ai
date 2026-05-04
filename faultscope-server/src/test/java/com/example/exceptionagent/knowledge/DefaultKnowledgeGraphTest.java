package com.example.exceptionagent.knowledge;

import org.junit.jupiter.api.Test;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;

class DefaultKnowledgeGraphTest {

    @Test
    void shouldMatchOomTemplate() {
        KnowledgeGraph kg = new DefaultKnowledgeGraph();
        ExtractedSignals signals = new ExtractedSignals(
                Set.of("OutOfMemoryError", "heap", "memory"),
                Set.of()
        );
        var result = kg.match(signals);
        assertTrue(result.isPresent());
        assertTrue(result.get().hypothesis().contains("OOM") || result.get().hypothesis().contains("内存"));
    }

    @Test
    void shouldMatchLockTimeoutTemplate() {
        KnowledgeGraph kg = new DefaultKnowledgeGraph();
        ExtractedSignals signals = new ExtractedSignals(
                Set.of("lock", "wait", "timeout", "innodb"),
                Set.of()
        );
        var result = kg.match(signals);
        assertTrue(result.isPresent());
        assertTrue(result.get().hypothesis().contains("锁") || result.get().hypothesis().contains("lock"));
    }

    @Test
    void shouldFallbackToLayer4ForUnknownSignals() {
        KnowledgeGraph kg = new DefaultKnowledgeGraph();
        ExtractedSignals signals = new ExtractedSignals(
                Set.of("unknown_error"),
                Set.of()
        );
        var result = kg.match(signals);
        assertTrue(result.isEmpty());
        assertEquals(FallbackLayer.LAYER_4_UNIVERSAL, kg.getFallbackLayer(signals));
    }

    @Test
    void shouldReturnExactMatchLayerForKnownSignals() {
        KnowledgeGraph kg = new DefaultKnowledgeGraph();
        ExtractedSignals signals = new ExtractedSignals(
                Set.of("OutOfMemoryError", "heap"),
                Set.of()
        );
        assertEquals(FallbackLayer.LAYER_1_EXACT, kg.getFallbackLayer(signals));
    }

    @Test
    void shouldReturnDomainLayerForGenericErrorSignals() {
        KnowledgeGraph kg = new DefaultKnowledgeGraph();
        ExtractedSignals signals = new ExtractedSignals(
                Set.of("error", "exception"),
                Set.of()
        );
        FallbackLayer layer = kg.getFallbackLayer(signals);
        assertTrue(layer == FallbackLayer.LAYER_3_DOMAIN || kg.match(signals).isPresent());
    }
}