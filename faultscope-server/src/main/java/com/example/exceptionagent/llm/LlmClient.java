package com.example.exceptionagent.llm;

public interface LlmClient {
    String complete(String systemPrompt, String userPrompt);
}
