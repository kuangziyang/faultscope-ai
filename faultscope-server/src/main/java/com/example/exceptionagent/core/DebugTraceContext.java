package com.example.exceptionagent.core;

import java.util.List;

public final class DebugTraceContext {
    private static final ThreadLocal<List<DebugTraceEvent>> CURRENT = new ThreadLocal<>();

    private DebugTraceContext() {
    }

    public static void start(List<DebugTraceEvent> traces) {
        CURRENT.set(traces);
    }

    public static void clear() {
        CURRENT.remove();
    }

    public static void record(DebugTraceEvent event) {
        List<DebugTraceEvent> traces = CURRENT.get();
        if (traces != null) {
            traces.add(event);
        }
    }
}
