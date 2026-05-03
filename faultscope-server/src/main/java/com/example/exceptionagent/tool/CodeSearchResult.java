package com.example.exceptionagent.tool;

import java.util.List;

public record CodeSearchResult(boolean real, String summary, String excerpt, List<String> signals, double confidence) {
}
