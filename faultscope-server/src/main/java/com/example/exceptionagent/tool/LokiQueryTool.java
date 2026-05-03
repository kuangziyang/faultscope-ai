package com.example.exceptionagent.tool;

import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

@Component
public class LokiQueryTool {

    private final LokiProperties properties;
    private final HttpClient httpClient;

    public LokiQueryTool(LokiProperties properties) {
        this.properties = properties;
        this.httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    }

    public CommandResult query(String input) {
        String query = properties.query();
        // MVP 根据异常类型选择 LogQL；后续可以由 SupervisorAgent 下发服务名和时间窗口。
        if (input.toLowerCase().contains("outofmemoryerror")) {
            query = "{app=\"demo-service\"} |= \"OutOfMemoryError\"";
        } else if (input.toLowerCase().contains("transaction") || input.contains("事务") || input.toLowerCase().contains("lock wait")) {
            query = "{app=\"faultscope-demo-service\"} |= \"Transaction timed out\"";
        }
        return queryLogql(query);
    }

    public CommandResult queryLogql(String query) {
        String url = properties.baseUrl().replaceAll("/$", "")
                + "/loki/api/v1/query_range?limit=" + properties.limit()
                + "&query=" + URLEncoder.encode(query, StandardCharsets.UTF_8);
        HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(10)).GET().build();
        try {
            // 直接调用 Loki HTTP API，避免强依赖 logcli 安装位置；ops-bastion 仍可用于生产 SSH/CLI 模式。
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            return new CommandResult(response.statusCode() >= 200 && response.statusCode() < 300 ? 0 : response.statusCode(),
                    response.body());
        } catch (IOException e) {
            return new CommandResult(1, "Loki 查询失败：" + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new CommandResult(130, "Loki 查询被中断");
        }
    }
}
