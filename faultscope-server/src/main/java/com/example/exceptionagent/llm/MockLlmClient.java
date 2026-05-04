package com.example.exceptionagent.llm;

public class MockLlmClient implements LlmClient {
    @Override
    public String complete(String systemPrompt, String userPrompt) {
        return "未配置真实大模型或模型调用不可用。本次结论将只基于规则和 EvidenceBoard 的真实工具证据生成。";
    }
}
