package com.example.exceptionagent.llm;

import com.example.exceptionagent.config.AgentCapabilityConfigService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

@Component
public class DashScopeCompatibleLlmClient implements LlmClient {
    private static final Logger log = LoggerFactory.getLogger(DashScopeCompatibleLlmClient.class);
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final String OPENAI_COMPATIBLE = "openai-compatible";
    private static final String OPENAI_RESPONSES = "openai-responses";
    private static final String ANTHROPIC = "anthropic";
    private static final String FOX = "fox";
    private static final String EMPTY_MODEL_TEXT = "__FAULTSCOPE_EMPTY_MODEL_TEXT__";

    private final String provider;
    private final String baseUrl;
    private final String apiKey;
    private final String model;
    private final String endpointPath;
    private final double temperature;
    private final int maxTokens;
    private final int timeoutSeconds;
    private final String reasoningEffort;
    private final boolean disableResponseStorage;
    private final HttpClient httpClient;
    private final AgentCapabilityConfigService configService;
    private final MockLlmClient fallback = new MockLlmClient();

    public DashScopeCompatibleLlmClient(
            @Value("${ai.provider:openai-compatible}") String provider,
            @Value("${ai.base-url:}") String baseUrl,
            @Value("${ai.api-key:}") String apiKey,
            @Value("${ai.model:qwen-plus}") String model,
            @Value("${ai.endpoint-path:}") String endpointPath,
            @Value("${ai.temperature:0.2}") double temperature,
            @Value("${ai.max-tokens:4096}") int maxTokens,
            @Value("${ai.timeout-seconds:120}") int timeoutSeconds,
            @Value("${ai.reasoning-effort:medium}") String reasoningEffort,
            @Value("${ai.disable-response-storage:false}") boolean disableResponseStorage,
            @Nullable AgentCapabilityConfigService configService
    ) {
        this.provider = provider;
        this.baseUrl = baseUrl;
        this.apiKey = apiKey;
        this.model = model;
        this.endpointPath = endpointPath;
        this.temperature = temperature;
        this.maxTokens = maxTokens;
        this.timeoutSeconds = timeoutSeconds;
        this.reasoningEffort = reasoningEffort;
        this.disableResponseStorage = disableResponseStorage;
        this.configService = configService;
        this.httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    }

    @Override
    public String complete(String systemPrompt, String userPrompt) {
        ModelConfig config = activeConfig();
        if (config.baseUrl().isBlank() || config.apiKey().isBlank()) {
            // 本地无 key 时保留 mock fallback，方便开发；真实环境应在本地配置文件提供 key。
            log.warn("模型调用跳过：baseUrl 或 apiKey 未配置，已使用本地兜底模型 provider={} model={}",
                    config.normalizedProvider(), config.model());
            return fallback.complete(systemPrompt, userPrompt);
        }
        if (ANTHROPIC.equals(config.normalizedProvider())) {
            return callAnthropic(config, systemPrompt, userPrompt);
        }
        if (OPENAI_RESPONSES.equals(config.normalizedProvider()) || FOX.equals(config.normalizedProvider())) {
            return callOpenAiResponses(config, systemPrompt, userPrompt);
        }
        return callOpenAiCompatible(config, systemPrompt, userPrompt);
    }

    private String callOpenAiCompatible(ModelConfig config, String systemPrompt, String userPrompt) {
        String body = openAiRequestBody(config, systemPrompt, userPrompt);
        URI uri = URI.create(config.baseUrl().replaceAll("/$", "") + config.openAiEndpointPath());
        log.info("模型调用开始：provider={} model={} url={} systemLength={} userLength={}",
                config.normalizedProvider(), config.model(), uri, length(systemPrompt), length(userPrompt));
        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(requestTimeout(config))
                .header("Authorization", "Bearer " + config.apiKey())
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        try {
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() >= 200 && response.statusCode() < 300) {
                log.info("模型调用成功：provider={} model={} status={} responseLength={}",
                        config.normalizedProvider(), config.model(), response.statusCode(), length(response.body()));
                return extractContent(response.body());
            }
            String message = "模型服务调用失败，HTTP 状态码：" + response.statusCode() + "，响应：" + compact(response.body());
            log.warn("模型调用失败：provider={} model={} url={} status={} response={}",
                    config.normalizedProvider(), config.model(), uri, response.statusCode(), compact(response.body()));
            return message;
        } catch (IOException e) {
            if (isTimeout(e)) {
                log.warn("模型调用超时：provider={} model={} url={} timeoutSeconds={} error={}",
                        config.normalizedProvider(), config.model(), uri, config.timeoutSeconds(), e.getMessage());
                return "模型服务调用超时，请检查模型服务响应速度或调大 Model.timeoutSeconds";
            }
            log.warn("模型调用异常：provider={} model={} url={} error={}",
                    config.normalizedProvider(), config.model(), uri, e.getMessage(), e);
            return "模型服务调用失败：" + e.getMessage();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("模型调用被中断：provider={} model={} url={}", config.normalizedProvider(), config.model(), uri);
            return "模型服务调用被中断";
        }
    }

    private String callAnthropic(ModelConfig config, String systemPrompt, String userPrompt) {
        String body = anthropicRequestBody(config, systemPrompt, userPrompt);
        URI uri = URI.create(config.baseUrl().replaceAll("/$", "") + config.anthropicEndpointPath());
        log.info("模型调用开始：provider={} model={} url={} systemLength={} userLength={}",
                config.normalizedProvider(), config.model(), uri, length(systemPrompt), length(userPrompt));
        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(requestTimeout(config))
                .header("x-api-key", config.apiKey())
                .header("anthropic-version", "2023-06-01")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        try {
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() >= 200 && response.statusCode() < 300) {
                log.info("模型调用成功：provider={} model={} status={} responseLength={}",
                        config.normalizedProvider(), config.model(), response.statusCode(), length(response.body()));
                return extractAnthropicContent(response.body());
            }
            String message = "模型服务调用失败，HTTP 状态码：" + response.statusCode() + "，响应：" + compact(response.body());
            log.warn("模型调用失败：provider={} model={} url={} status={} response={}",
                    config.normalizedProvider(), config.model(), uri, response.statusCode(), compact(response.body()));
            return message;
        } catch (IOException e) {
            if (isTimeout(e)) {
                log.warn("模型调用超时：provider={} model={} url={} timeoutSeconds={} error={}",
                        config.normalizedProvider(), config.model(), uri, config.timeoutSeconds(), e.getMessage());
                return "模型服务调用超时，请检查模型服务响应速度或调大 Model.timeoutSeconds";
            }
            log.warn("模型调用异常：provider={} model={} url={} error={}",
                    config.normalizedProvider(), config.model(), uri, e.getMessage(), e);
            return "模型服务调用失败：" + e.getMessage();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("模型调用被中断：provider={} model={} url={}", config.normalizedProvider(), config.model(), uri);
            return "模型服务调用被中断";
        }
    }

    private String callOpenAiResponses(ModelConfig config, String systemPrompt, String userPrompt) {
        String body = openAiResponsesRequestBody(config, systemPrompt, userPrompt);
        URI uri = URI.create(config.baseUrl().replaceAll("/$", "") + config.responsesEndpointPath());
        log.info("模型调用开始：provider={} model={} url={} systemLength={} userLength={}",
                config.normalizedProvider(), config.model(), uri, length(systemPrompt), length(userPrompt));
        log.info("模型请求摘要：provider={} body={}", config.normalizedProvider(), compact(body));
        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(requestTimeout(config))
                .header("Authorization", "Bearer " + config.apiKey())
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        try {
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() >= 200 && response.statusCode() < 300) {
                log.info("模型调用成功：provider={} model={} status={} responseLength={}",
                        config.normalizedProvider(), config.model(), response.statusCode(), length(response.body()));
                String text = extractResponsesContent(response.body());
                if (EMPTY_MODEL_TEXT.equals(text)) {
                    log.warn("Responses 返回空文本，自动降级到 chat/completions：provider={} model={}",
                            config.normalizedProvider(), config.model());
                    return callOpenAiChatCompletions(config, systemPrompt, combinedPrompt(systemPrompt, userPrompt));
                }
                return text;
            }
            String message = "模型服务调用失败，HTTP 状态码：" + response.statusCode() + "，响应：" + compact(response.body());
            log.warn("模型调用失败：provider={} model={} url={} status={} response={}",
                    config.normalizedProvider(), config.model(), uri, response.statusCode(), compact(response.body()));
            return message;
        } catch (IOException e) {
            if (isTimeout(e)) {
                log.warn("模型调用超时：provider={} model={} url={} timeoutSeconds={} error={}",
                        config.normalizedProvider(), config.model(), uri, config.timeoutSeconds(), e.getMessage());
                return "模型服务调用超时，请检查模型服务响应速度或调大 Model.timeoutSeconds";
            }
            log.warn("模型调用异常：provider={} model={} url={} error={}",
                    config.normalizedProvider(), config.model(), uri, e.getMessage(), e);
            return "模型服务调用失败：" + e.getMessage();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("模型调用被中断：provider={} model={} url={}", config.normalizedProvider(), config.model(), uri);
            return "模型服务调用被中断";
        }
    }

    private String openAiRequestBody(ModelConfig config, String systemPrompt, String userPrompt) {
        try {
            ObjectNode root = OBJECT_MAPPER.createObjectNode();
            root.put("model", config.model());
            if (config.isGpt5Family()) {
                // 部分 Codex / OpenAI 兼容代理对 GPT-5 系列使用新参数名；继续传 max_tokens 可能得到 200 但无可见文本。
                root.put("max_completion_tokens", config.maxTokens());
                if (!config.reasoningEffort().equals("none")) {
                    root.put("reasoning_effort", config.reasoningEffort());
                }
            } else {
                root.put("temperature", config.temperature());
                root.put("max_tokens", config.maxTokens());
            }
            ArrayNode messages = root.putArray("messages");
            messages.add(message("system", systemPrompt));
            messages.add(message("user", userPrompt));
            return OBJECT_MAPPER.writeValueAsString(root);
        } catch (IOException e) {
            throw new IllegalStateException("构造模型请求失败", e);
        }
    }

    private String callOpenAiChatCompletions(ModelConfig config, String systemPrompt, String userPrompt) {
        String body = openAiRequestBody(config, systemPrompt, userPrompt);
        URI uri = URI.create(config.baseUrl().replaceAll("/$", "") + config.openAiEndpointPath());
        log.info("模型降级调用开始：provider=chat-completions model={} url={} systemLength={} userLength={}",
                config.model(), uri, length(systemPrompt), length(userPrompt));
        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(requestTimeout(config))
                .header("Authorization", "Bearer " + config.apiKey())
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        try {
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() >= 200 && response.statusCode() < 300) {
                log.info("模型降级调用成功：provider=chat-completions model={} status={} responseLength={}",
                        config.model(), response.statusCode(), length(response.body()));
                return extractContent(response.body());
            }
            log.warn("模型降级调用失败：provider=chat-completions model={} url={} status={} response={}",
                    config.model(), uri, response.statusCode(), compact(response.body()));
            return "模型服务调用失败，HTTP 状态码：" + response.statusCode() + "，响应：" + compact(response.body());
        } catch (IOException e) {
            if (isTimeout(e)) {
                log.warn("模型降级调用超时：provider=chat-completions model={} url={} timeoutSeconds={} error={}",
                        config.model(), uri, config.timeoutSeconds(), e.getMessage());
                return "模型服务调用超时，请检查模型服务响应速度或调大 Model.timeoutSeconds";
            }
            log.warn("模型降级调用异常：provider=chat-completions model={} url={} error={}",
                    config.model(), uri, e.getMessage(), e);
            return "模型服务调用失败：" + e.getMessage();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("模型降级调用被中断：provider=chat-completions model={} url={}", config.model(), uri);
            return "模型服务调用被中断";
        }
    }

    private String anthropicRequestBody(ModelConfig config, String systemPrompt, String userPrompt) {
        try {
            ObjectNode root = OBJECT_MAPPER.createObjectNode();
            root.put("model", config.model());
            root.put("temperature", config.temperature());
            root.put("max_tokens", config.maxTokens());
            root.put("system", systemPrompt);
            ArrayNode messages = root.putArray("messages");
            messages.add(message("user", userPrompt));
            return OBJECT_MAPPER.writeValueAsString(root);
        } catch (IOException e) {
            throw new IllegalStateException("构造模型请求失败", e);
        }
    }

    private String openAiResponsesRequestBody(ModelConfig config, String systemPrompt, String userPrompt) {
        try {
            ObjectNode root = OBJECT_MAPPER.createObjectNode();
            root.put("model", config.model());
            root.put("max_output_tokens", config.maxTokens());
            root.put("store", !config.disableResponseStorage());
            if (!config.reasoningEffort().equals("none")) {
                ObjectNode reasoning = root.putObject("reasoning");
                reasoning.put("effort", config.reasoningEffort());
            }
            if (config.model().startsWith("gpt-5") || FOX.equals(config.normalizedProvider())) {
                ObjectNode text = root.putObject("text");
                ObjectNode format = text.putObject("format");
                format.put("type", "text");
                text.put("verbosity", "low");
            }
            ArrayNode input = root.putArray("input");
            input.add(responseMessage("developer", systemPrompt));
            input.add(responseMessage("user", userPrompt));
            return OBJECT_MAPPER.writeValueAsString(root);
        } catch (IOException e) {
            throw new IllegalStateException("构造模型请求失败", e);
        }
    }

    private ObjectNode message(String role, String content) {
        ObjectNode node = OBJECT_MAPPER.createObjectNode();
        node.put("role", role);
        node.put("content", content);
        return node;
    }

    private ObjectNode responseMessage(String role, String content) {
        ObjectNode node = OBJECT_MAPPER.createObjectNode();
        node.put("type", "message");
        node.put("role", role);
        ArrayNode contentList = node.putArray("content");
        ObjectNode text = contentList.addObject();
        text.put("type", "input_text");
        text.put("text", content);
        return node;
    }

    private String compact(String text) {
        if (text == null || text.isBlank()) {
            return "";
        }
        String normalized = text.replace('\n', ' ').replace('\r', ' ');
        return normalized.length() > 300 ? normalized.substring(0, 300) + "..." : normalized;
    }

    private int length(String text) {
        return text == null ? 0 : text.length();
    }

    private String extractContent(String body) {
        // OpenAI-compatible 接口返回 OpenAI 风格 JSON，用结构化解析避免正则处理长响应时栈溢出。
        try {
            JsonNode root = OBJECT_MAPPER.readTree(body);
            JsonNode choices = root.path("choices");
            if (choices.isArray() && !choices.isEmpty()) {
                String content = choices.get(0).path("message").path("content").asText("");
                if (!content.isBlank()) {
                    return content;
                }
                log.warn("模型响应为空：format=chat.completions reason=message.content_empty response={}", compact(body));
            }
        } catch (IOException ignored) {
            // 返回不是标准 JSON 时保留原文，便于前端暴露模型服务错误。
        }
        return body;
    }

    private String extractAnthropicContent(String body) {
        try {
            JsonNode root = OBJECT_MAPPER.readTree(body);
            JsonNode content = root.path("content");
            if (content.isArray() && !content.isEmpty()) {
                String text = content.get(0).path("text").asText("");
                if (!text.isBlank()) {
                    return text;
                }
            }
        } catch (IOException ignored) {
            // 返回不是标准 JSON 时保留原文，便于前端暴露模型服务错误。
        }
        return body;
    }

    private String extractResponsesContent(String body) {
        try {
            JsonNode root = OBJECT_MAPPER.readTree(body);
            String directText = root.path("output_text").asText("");
            if (!directText.isBlank()) {
                log.info("模型响应解析完成：format=responses.output_text textLength={}", directText.length());
                return directText;
            }
            JsonNode output = root.path("output");
            if (output.isArray()) {
                for (JsonNode item : output) {
                    JsonNode content = item.path("content");
                    if (content.isArray()) {
                        for (JsonNode piece : content) {
                            String text = piece.path("text").asText("");
                            if (text.isBlank()) {
                                text = piece.path("output_text").asText("");
                            }
                            if (!text.isBlank()) {
                                log.info("模型响应解析完成：format=responses.output.content textLength={}", text.length());
                                return text;
                            }
                        }
                    }
                }
            }
            JsonNode usage = root.path("usage");
            log.warn("模型响应未提取到文本：format=responses status={} outputSize={} outputTokens={} reasoningTokens={} response={}",
                    root.path("status").asText(""),
                    output.isArray() ? output.size() : -1,
                    usage.path("output_tokens").asInt(-1),
                    usage.path("output_tokens_details").path("reasoning_tokens").asInt(-1),
                    compact(body));
        } catch (IOException ignored) {
            // 返回不是标准 JSON 时保留原文，便于前端暴露模型服务错误。
            log.warn("模型响应不是标准 JSON：response={}", compact(body));
        }
        return EMPTY_MODEL_TEXT;
    }

    private String combinedPrompt(String systemPrompt, String userPrompt) {
        return """
                请严格遵守以下系统指令，并只输出系统指令要求的内容。

                系统指令：
                %s

                用户请求：
                %s
                """.formatted(systemPrompt, userPrompt);
    }

    private ModelConfig activeConfig() {
        if (configService == null) {
            return new ModelConfig(provider, baseUrl, apiKey, model, endpointPath, temperature, maxTokens,
                    timeoutSeconds, reasoningEffort, disableResponseStorage);
        }
        return new ModelConfig(
                configService.value("Model", "provider", provider),
                configService.value("Model", "baseUrl", baseUrl),
                configService.value("Model", "apiKey", apiKey),
                configService.value("Model", "model", model),
                configService.value("Model", "endpointPath", endpointPath),
                doubleValue("temperature", temperature),
                configService.intValue("Model", "maxTokens", maxTokens),
                configService.intValue("Model", "timeoutSeconds", timeoutSeconds),
                configService.value("Model", "reasoningEffort", reasoningEffort),
                booleanValue("disableResponseStorage", disableResponseStorage)
        );
    }

    private Duration requestTimeout(ModelConfig config) {
        return Duration.ofSeconds(Math.max(10, Math.min(config.timeoutSeconds(), 600)));
    }

    private boolean isTimeout(IOException e) {
        return e instanceof java.net.http.HttpTimeoutException
                || e instanceof java.net.SocketTimeoutException
                || (e.getMessage() != null && e.getMessage().toLowerCase().contains("timed out"));
    }

    private double doubleValue(String key, double fallback) {
        String value = configService.value("Model", key, "");
        if (value.isBlank()) {
            return fallback;
        }
        try {
            return Double.parseDouble(value);
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private boolean booleanValue(String key, boolean fallback) {
        String value = configService.value("Model", key, "");
        if (value.isBlank()) {
            return fallback;
        }
        return "true".equalsIgnoreCase(value) || "1".equals(value) || "yes".equalsIgnoreCase(value);
    }

    private record ModelConfig(String provider, String baseUrl, String apiKey, String model,
                               String endpointPath, double temperature, int maxTokens,
                               int timeoutSeconds, String reasoningEffort, boolean disableResponseStorage) {
        private ModelConfig {
            provider = provider == null ? "" : provider;
            baseUrl = baseUrl == null ? "" : baseUrl;
            apiKey = apiKey == null ? "" : apiKey;
            model = model == null ? "" : model;
            endpointPath = endpointPath == null ? "" : endpointPath;
            timeoutSeconds = timeoutSeconds <= 0 ? 120 : timeoutSeconds;
            reasoningEffort = reasoningEffort == null ? "" : reasoningEffort;
        }

        String normalizedProvider() {
            String value = provider.trim().toLowerCase();
            if (value.equals("claude")) {
                return ANTHROPIC;
            }
            if (value.equals(FOX)) {
                return FOX;
            }
            if (value.equals(OPENAI_RESPONSES) || value.equals("responses") || value.equals("gpt-5.5")
                    || value.equals("gpt5.5") || value.equals("gpt-5.5-pro") || value.equals("gpt5.5-pro")) {
                return OPENAI_RESPONSES;
            }
            if ((value.equals(OPENAI_COMPATIBLE) || value.equals("openai") || value.equals("gpt")
                    || value.equals("dashscope") || value.equals("qwen") || value.equals("minimax") || value.isBlank())
                    && model.trim().startsWith("gpt-5.5")) {
                return OPENAI_RESPONSES;
            }
            if (value.equals("openai") || value.equals("gpt") || value.equals("dashscope") || value.equals("qwen")
                    || value.equals("minimax") || value.isBlank()) {
                return OPENAI_COMPATIBLE;
            }
            return value;
        }

        String openAiEndpointPath() {
            if (endpointPath == null || endpointPath.isBlank() || endpointPath.equals("/responses")) {
                return "/chat/completions";
            }
            return endpointPath.startsWith("/") ? endpointPath : "/" + endpointPath;
        }

        String anthropicEndpointPath() {
            if (endpointPath == null || endpointPath.isBlank()) {
                return "/v1/messages";
            }
            return endpointPath.startsWith("/") ? endpointPath : "/" + endpointPath;
        }

        String responsesEndpointPath() {
            if (endpointPath == null || endpointPath.isBlank() || endpointPath.equals("/chat/completions")) {
                return "/responses";
            }
            return endpointPath.startsWith("/") ? endpointPath : "/" + endpointPath;
        }

        public String model() {
            return model == null || model.isBlank() ? "qwen-plus" : model;
        }

        public int maxTokens() {
            return Math.max(1, maxTokens);
        }

        public String reasoningEffort() {
            String value = reasoningEffort.trim().toLowerCase();
            return value.isBlank() ? "medium" : value;
        }

        public boolean disableResponseStorage() {
            return disableResponseStorage;
        }

        boolean isGpt5Family() {
            return model().trim().toLowerCase().startsWith("gpt-5");
        }

    }
}
