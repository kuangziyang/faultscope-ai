package com.example.exceptionagent.knowledge;

import java.util.Set;

public record ExtractedSignals(
        Set<String> signals,
        Set<String> metadata
) {}