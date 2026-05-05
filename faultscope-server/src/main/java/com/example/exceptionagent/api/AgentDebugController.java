package com.example.exceptionagent.api;

import com.example.exceptionagent.core.AgentDebugService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/agent-debug")
public class AgentDebugController {
    private final AgentDebugService agentDebugService;

    public AgentDebugController(AgentDebugService agentDebugService) {
        this.agentDebugService = agentDebugService;
    }

    @PostMapping("/run")
    public AgentDebugService.AgentDebugResult run(@Valid @RequestBody AgentDebugService.AgentDebugRequest request) {
        return agentDebugService.run(request);
    }
}
