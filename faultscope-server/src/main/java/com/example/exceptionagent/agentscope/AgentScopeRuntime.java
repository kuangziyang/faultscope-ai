package com.example.exceptionagent.agentscope;

import io.agentscope.core.memory.InMemoryMemory;
import io.agentscope.core.memory.Memory;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.session.InMemorySession;
import io.agentscope.core.session.Session;
import io.agentscope.core.state.SimpleSessionKey;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class AgentScopeRuntime {
    private static final String MEMORY_COMPONENT = "faultscope-memory";

    private final Session session = new InMemorySession();
    private final Map<String, Memory> memories = new ConcurrentHashMap<>();

    public Memory memory(String sessionId) {
        return memories.computeIfAbsent(sessionId, id -> {
            Memory memory = new InMemoryMemory();
            if (session.exists(SimpleSessionKey.of(id))) {
                memory.loadFrom(session, SimpleSessionKey.of(id));
            }
            return memory;
        });
    }

    public void addUserMessage(String sessionId, String content) {
        addMessage(sessionId, "User", MsgRole.USER, content);
    }

    public void addAssistantMessage(String sessionId, String name, String content) {
        addMessage(sessionId, name, MsgRole.ASSISTANT, content);
    }

    public void addToolMessage(String sessionId, String name, String content) {
        addMessage(sessionId, name, MsgRole.TOOL, content);
    }

    public List<Msg> messages(String sessionId) {
        return memory(sessionId).getMessages();
    }

    private void addMessage(String sessionId, String name, MsgRole role, String content) {
        Memory memory = memory(sessionId);
        memory.addMessage(Msg.builder()
                .name(name)
                .role(role)
                .textContent(content == null ? "" : content)
                .build());
        session.save(SimpleSessionKey.of(sessionId), MEMORY_COMPONENT, memory.getMessages());
    }
}
