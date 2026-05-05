package com.example.exceptionagent.api;

import com.example.exceptionagent.config.KnowledgeDocument;
import com.example.exceptionagent.config.KnowledgeDocumentService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/knowledge-documents")
public class KnowledgeDocumentController {
    private final KnowledgeDocumentService knowledgeDocumentService;

    public KnowledgeDocumentController(KnowledgeDocumentService knowledgeDocumentService) {
        this.knowledgeDocumentService = knowledgeDocumentService;
    }

    @GetMapping
    public List<KnowledgeDocument> list() {
        return knowledgeDocumentService.list();
    }

    @PutMapping
    public List<KnowledgeDocument> save(@Valid @RequestBody SaveKnowledgeDocumentsRequest request) {
        return knowledgeDocumentService.saveAll(request.items());
    }

    @DeleteMapping("/{id}")
    public void delete(@PathVariable("id") long id) {
        knowledgeDocumentService.delete(id);
    }

    public record SaveKnowledgeDocumentsRequest(List<KnowledgeDocument> items) {
    }
}
