package com.example.exceptionagent.llm;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class DashScopeCompatibleLlmClient implements LlmClient {
    private static final Pattern CONTENT_PATTERN = Pattern.compile("\"content\"\\s*:\\s*\"((?:\\\\.|[^\"])*)\"");

    private final String baseUrl;
    private final String apiKey;
    private final String model;
    private final HttpClient httpClient;
    private final MockLlmClient fallback = new MockLlmClient();

    public DashScopeCompatibleLlmClient(
            @Value("${ai.base-url:}") String baseUrl,
            @Value("${ai.api-key:}") String apiKey,
            @Value("${ai.model:qwen-plus}") String model
    ) {
        this.baseUrl = baseUrl;
        this.apiKey = apiKey;
        this.model = model;
        this.httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    }

    @Override
    public String complete(String systemPrompt, String userPrompt) {
        if (baseUrl == null || baseUrl.isBlank() || apiKey == null || apiKey.isBlank()) {
            // 本地无 key 时保留 mock fallback，方便开发；真实环境应在本地配置文件提供 key。
            return fallback.complete(systemPrompt, userPrompt);
        }
        String body = """
                {"model":"%s","messages":[{"role":"system","content":"%s"},{"role":"user","content":"%s"}],"temperature":0.2}
                """.formatted(escape(model), escape(systemPrompt), escape(userPrompt));
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl.replaceAll("/$", "") + "/chat/completions"))
                .timeout(Duration.ofSeconds(60))
                .header("Authorization", "Bearer " + apiKey)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        try {
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() >= 200 && response.statusCode() < 300) {
                return extractContent(response.body());
            }
            return "模型服务调用失败，HTTP 状态码：" + response.statusCode();
        } catch (IOException e) {
            return "模型服务调用失败：" + e.getMessage();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "模型服务调用被中断";
        }
    }

    private String escape(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "");
    }

    private String extractContent(String body) {
        // DashScope compatible 接口返回 OpenAI 风格 JSON，这里只提取 assistant message content。
        Matcher matcher = CONTENT_PATTERN.matcher(body);
        String content = null;
        while (matcher.find()) {
            content = matcher.group(1);
        }
        if (content == null || content.isBlank()) {
            return body;
        }
        return content.replace("\\n", "\n").replace("\\\"", "\"").replace("\\\\", "\\");
    }
}
