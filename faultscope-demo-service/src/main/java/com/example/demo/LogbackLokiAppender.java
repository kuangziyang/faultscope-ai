package com.example.demo;

import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.AppenderBase;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class LogbackLokiAppender extends AppenderBase<ILoggingEvent> {
    private static final Pattern TRACE_ID_PATTERN = Pattern.compile("traceId=([^\\s,]+)|(txn-demo-[0-9a-fA-F-]+)");

    private final HttpClient httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private String lokiBaseUrl = "http://localhost:3100";
    private String app = "faultscope-demo-service";

    public void setLokiBaseUrl(String lokiBaseUrl) {
        this.lokiBaseUrl = lokiBaseUrl;
    }

    public void setApp(String app) {
        this.app = app;
    }

    @Override
    protected void append(ILoggingEvent event) {
        if (!isStarted()) {
            return;
        }
        String line = renderLine(event);
        String traceId = extractTraceId(line);
        String payload = """
                {
                  "streams": [
                    {
                      "stream": {
                        "app": "%s",
                        "service": "%s",
                        "level": "%s",
                        "logger": "%s",
                        "traceId": "%s"
                      },
                      "values": [
                        ["%d", "%s"]
                      ]
                    }
                  ]
                }
                """.formatted(escape(app), escape(app), escape(event.getLevel().levelStr.toLowerCase()),
                escape(event.getLoggerName()), escape(traceId), Instant.now().toEpochMilli() * 1_000_000,
                escape(line).replace("\\n", " "));
        HttpRequest request = HttpRequest.newBuilder(URI.create(lokiBaseUrl.replaceAll("/$", "") + "/loki/api/v1/push"))
                .timeout(Duration.ofSeconds(3))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(payload))
                .build();
        try {
            httpClient.send(request, HttpResponse.BodyHandlers.discarding());
        } catch (Exception ignored) {
            // Demo appender must never break business logging.
        }
    }

    private String renderLine(ILoggingEvent event) {
        StringBuilder builder = new StringBuilder()
                .append(Instant.ofEpochMilli(event.getTimeStamp()))
                .append(' ')
                .append(event.getLevel())
                .append(' ')
                .append(app)
                .append(" [")
                .append(event.getThreadName())
                .append("] ")
                .append(event.getLoggerName())
                .append(" : ")
                .append(event.getFormattedMessage());
        IThrowableProxy throwableProxy = event.getThrowableProxy();
        if (throwableProxy != null) {
            builder.append('\n').append(ThrowableProxyUtil.asString(throwableProxy));
        }
        return builder.toString();
    }

    private String extractTraceId(String line) {
        Matcher matcher = TRACE_ID_PATTERN.matcher(line);
        if (!matcher.find()) {
            return "none";
        }
        return matcher.group(1) == null ? matcher.group(2) : matcher.group(1);
    }

    private String escape(String value) {
        return value == null ? "" : value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "");
    }
}
