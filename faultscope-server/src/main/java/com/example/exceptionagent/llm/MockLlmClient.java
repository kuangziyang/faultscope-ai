package com.example.exceptionagent.llm;

public class MockLlmClient implements LlmClient {
    @Override
    public String complete(String systemPrompt, String userPrompt) {
        return "基于证据，最可能根因是导出接口一次性加载超大结果集，导致堆内存峰值并触发 OOM。";
    }
}
