package com.example.exceptionagent.api;

import com.example.exceptionagent.core.AnalysisConversationService;
import com.example.exceptionagent.core.ConversationResult;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/analysis-sessions")
public class AnalysisSessionController {
    private final AnalysisConversationService conversationService;

    public AnalysisSessionController(AnalysisConversationService conversationService) {
        this.conversationService = conversationService;
    }

    @PostMapping
    public ConversationResult start(@Valid @RequestBody MessageRequest request) {
        return conversationService.start(request.input());
    }

    @PostMapping("/{sessionId}/messages")
    public ConversationResult continueWith(@PathVariable("sessionId") String sessionId, @Valid @RequestBody MessageRequest request) {
        return conversationService.continueWith(sessionId, request.input());
    }

    @GetMapping("/{sessionId}")
    public ConversationResult get(@PathVariable("sessionId") String sessionId) {
        return conversationService.get(sessionId);
    }

    public record MessageRequest(@NotBlank String input) {
    }
}
