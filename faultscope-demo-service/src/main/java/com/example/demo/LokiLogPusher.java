package com.example.demo;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;

@Component
public class LokiLogPusher {
    private final String lokiBaseUrl;
    private final HttpClient httpClient = HttpClient.newHttpClient();

    public LokiLogPusher(@Value("${loki.base-url}") String lokiBaseUrl) {
        this.lokiBaseUrl = lokiBaseUrl;
    }

    public void push(String app, String traceId, String log) {
        String payload = """
                {
                  "streams": [
                    {
                      "stream": {
                        "app": "%s",
                        "service": "%s",
                        "level": "error",
                        "traceId": "%s"
                      },
                      "values": [
                        ["%d", "%s"]
                      ]
                    }
                  ]
                }
                """.formatted(escape(app), escape(app), escape(traceId), Instant.now().toEpochMilli() * 1_000_000,
                escape(log).replace("\\n", " "));
        HttpRequest request = HttpRequest.newBuilder(URI.create(lokiBaseUrl.replaceAll("/$", "") + "/loki/api/v1/push"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(payload))
                .build();
        try {
            httpClient.send(request, HttpResponse.BodyHandlers.discarding());
        } catch (Exception e) {
            throw new IllegalStateException("Push log to Loki failed: " + e.getMessage(), e);
        }
    }

    private String escape(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "");
    }
}
