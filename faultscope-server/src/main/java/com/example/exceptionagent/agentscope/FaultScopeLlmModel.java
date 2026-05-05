package com.example.exceptionagent.agentscope;

import com.example.exceptionagent.core.DebugTraceContext;
import com.example.exceptionagent.core.DebugTraceEvent;
import com.example.exceptionagent.llm.LlmClient;
import io.agentscope.core.message.ContentBlock;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.model.ChatModelBase;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.ToolSchema;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import reactor.core.publisher.Flux;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class FaultScopeLlmModel extends ChatModelBase {
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final String modelName;
    private final LlmClient llmClient;
    private final String traceAgentName;
    private final String tracePhase;
    private final String traceAction;

    public FaultScopeLlmModel(String modelName, LlmClient llmClient) {
        this(modelName, llmClient, modelName, "LLM_CALL", "大模型调用");
    }

    public FaultScopeLlmModel(String modelName, LlmClient llmClient,
                              String traceAgentName, String tracePhase, String traceAction) {
        this.modelName = modelName;
        this.llmClient = llmClient;
        this.traceAgentName = traceAgentName;
        this.tracePhase = tracePhase;
        this.traceAction = traceAction;
    }

    @Override
    protected Flux<ChatResponse> doStream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
        String systemPrompt = systemPrompt(messages);
        String userPrompt = conversationPrompt(messages, tools);
        long startedAt = System.nanoTime();
        String raw = llmClient.complete(systemPrompt, userPrompt);
        DebugTraceContext.record(DebugTraceEvent.of(
                tracePhase,
                traceAgentName,
                traceAction,
                "SYSTEM PROMPT:\n" + systemPrompt + "\n\nUSER PROMPT:\n" + userPrompt,
                raw,
                Math.max(0, (System.nanoTime() - startedAt) / 1_000_000),
                "SUCCESS",
                ""
        ));
        return Flux.just(ChatResponse.builder()
                .content(parseContent(raw))
                .finishReason("stop")
                .build());
    }

    @Override
    public String getModelName() {
        return modelName;
    }

    private String systemPrompt(List<Msg> messages) {
        return messages.stream()
                .filter(message -> message.getRole() == MsgRole.SYSTEM)
                .map(Msg::getTextContent)
                .reduce((left, right) -> left + "\n" + right)
                .orElse("");
    }

    private String conversationPrompt(List<Msg> messages, List<ToolSchema> tools) {
        StringBuilder builder = new StringBuilder();
        if (tools != null && !tools.isEmpty()) {
            builder.append("可用工具：\n");
            for (ToolSchema tool : tools) {
                builder.append("- ").append(tool.getName()).append("：").append(tool.getDescription()).append('\n');
            }
            builder.append("""

                    你可以通过输出如下 JSON 调用工具：
                    {"tool":"工具名","arguments":{...}}
                    注意：工具调用 JSON 是工具协议，不属于最终摘要；需要使用工具时必须只输出该 JSON。
                    工具返回后继续推理；如果任务完成，直接输出最终取证摘要，不要再调用工具。

                    """);
        }
        for (Msg message : messages) {
            if (message.getRole() == MsgRole.SYSTEM) {
                continue;
            }
            builder.append(message.getRole()).append(" ").append(message.getName()).append(":\n")
                    .append(message.getTextContent()).append("\n\n");
        }
        return builder.toString();
    }

    private List<ContentBlock> parseContent(String raw) {
        String text = raw == null ? "" : raw.trim();
        ToolUseBlock toolUse = parseToolUse(text);
        if (toolUse != null) {
            return List.of(toolUse);
        }
        return List.of(TextBlock.builder().text(raw == null ? "" : raw).build());
    }

    private ToolUseBlock parseToolUse(String raw) {
        if (raw.isBlank()) {
            return null;
        }
        String json = extractJson(raw);
        if (json.isBlank()) {
            return null;
        }
        try {
            JsonNode node = OBJECT_MAPPER.readTree(json);
            String tool = node.path("tool").asText("");
            if (tool.isBlank()) {
                tool = node.path("toolName").asText("");
            }
            if (tool.isBlank()) {
                return null;
            }
            Map<String, Object> input = OBJECT_MAPPER.convertValue(node.path("arguments"), Map.class);
            return ToolUseBlock.builder()
                    .id("tool_call_" + UUID.randomUUID())
                    .name(tool)
                    .input(input == null ? Map.of() : input)
                    .build();
        } catch (Exception ignored) {
            return null;
        }
    }

    private String extractJson(String raw) {
        int start = raw.indexOf('{');
        int end = raw.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return "";
        }
        return raw.substring(start, end + 1);
    }
}
