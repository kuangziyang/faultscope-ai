package com.example.exceptionagent.api;

import com.example.exceptionagent.config.PromptTemplateItem;
import com.example.exceptionagent.config.PromptTemplateService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/prompt-templates")
public class PromptTemplateController {
    private final PromptTemplateService promptTemplateService;

    public PromptTemplateController(PromptTemplateService promptTemplateService) {
        this.promptTemplateService = promptTemplateService;
    }

    @GetMapping
    public List<PromptTemplateItem> list() {
        return promptTemplateService.list();
    }

    @PutMapping
    public List<PromptTemplateItem> save(@Valid @RequestBody SavePromptTemplatesRequest request) {
        return promptTemplateService.saveAll(request.items());
    }

    public record SavePromptTemplatesRequest(List<PromptTemplateItem> items) {
    }
}
