package com.example.exceptionagent.tool;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "loki")
public record LokiProperties(String baseUrl, String query, int limit, int lookbackHours) {
    public LokiProperties {
        if (baseUrl == null || baseUrl.isBlank()) {
            baseUrl = "http://localhost:3100";
        }
        if (query == null || query.isBlank()) {
            query = "{app=\"demo-service\"} |= \"OutOfMemoryError\"";
        }
        if (limit <= 0) {
            limit = 20;
        }
        if (lookbackHours <= 0) {
            lookbackHours = 24;
        }
    }
}
