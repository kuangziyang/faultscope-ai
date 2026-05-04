package com.example.exceptionagent.api;

import com.example.exceptionagent.core.AnalysisResult;
import com.example.exceptionagent.core.AnalysisService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@RestController
@RequestMapping("/api")
public class AnalysisController {

    private final AnalysisService analysisService;
    private final Map<String, AnalysisResult> results = new ConcurrentHashMap<>();

    public AnalysisController(AnalysisService analysisService) {
        this.analysisService = analysisService;
    }

    @GetMapping("/health")
    public Map<String, String> health() {
        return Map.of("status", "UP");
    }

    @PostMapping("/analysis-tasks")
    public AnalysisResult create(@Valid @RequestBody CreateAnalysisRequest request) {
        AnalysisResult result = analysisService.analyze(request.input());
        results.put(result.task().id(), result);
        return result;
    }

    @GetMapping("/analysis-tasks/latest")
    public AnalysisResult latest() {
        return results.values().stream().reduce((first, second) -> second).orElse(null);
    }

    @GetMapping("/analysis-tasks/{id}")
    public AnalysisResult get(@PathVariable("id") String id) {
        return results.get(id);
    }

    public record CreateAnalysisRequest(@NotBlank String input) {
    }
}
