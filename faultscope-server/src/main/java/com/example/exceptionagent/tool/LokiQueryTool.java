package com.example.exceptionagent.tool;

import com.example.exceptionagent.config.AgentCapabilityConfigService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class LokiQueryTool {
    private static final Pattern TRACE_ID_PATTERN = Pattern.compile("traceId[=:]\\s*([A-Za-z0-9_.:-]+)|(txn-demo-[0-9a-fA-F-]+)");
    private static final Pattern LOGGER_PATTERN = Pattern.compile("([a-zA-Z_$][\\w$]*\\.){2,}[A-Z][\\w$]*(?:\\$[\\w$]+)?");
    private static final Pattern SELECTOR_PATTERN = Pattern.compile("\\{[^}]+}");

    private final LokiProperties properties;
    private final AgentCapabilityConfigService configService;
    private final HttpClient httpClient;

    public LokiQueryTool(LokiProperties properties) {
        this(properties, null);
    }

    @Autowired
    public LokiQueryTool(LokiProperties properties, @Nullable AgentCapabilityConfigService configService) {
        this.properties = properties;
        this.configService = configService;
        this.httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    }

    public CommandResult query(String input) {
        return query(input, List.of());
    }

    public CommandResult query(String input, List<String> taskQueries) {
        LokiProperties activeProperties = activeProperties();
        List<String> logqls = buildCandidateQueries(input, taskQueries, selectors(activeProperties.query(), input));
        StringBuilder attempts = new StringBuilder();
        CommandResult lastSuccess = null;
        for (String logql : logqls) {
            CommandResult result = queryLogql(logql, activeProperties);
            attempts.append("LogQL: ").append(logql).append('\n').append(result.output()).append("\n\n");
            if (result.success()) {
                lastSuccess = result;
                if (hasLokiEntries(result.output())) {
                    return new CommandResult(0, attempts.toString());
                }
            }
        }
        if (lastSuccess != null) {
            return new CommandResult(0, attempts.toString());
        }
        return new CommandResult(1, attempts.isEmpty() ? "Loki 查询未执行：没有生成有效 LogQL" : attempts.toString());
    }

    public CommandResult queryLogql(String query) {
        return queryLogql(query, activeProperties());
    }

    private CommandResult queryLogql(String query, LokiProperties activeProperties) {
        String url = activeProperties.baseUrl().replaceAll("/$", "")
                + "/loki/api/v1/query_range?limit=" + activeProperties.limit()
                + "&since=" + activeProperties.lookbackHours() + "h"
                + "&direction=backward"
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

    private LokiProperties activeProperties() {
        if (configService == null) {
            return properties;
        }
        return new LokiProperties(
                configService.value("LogAgent", "baseUrl", properties.baseUrl()),
                configService.value("LogAgent", "query", properties.query()),
                configService.intValue("LogAgent", "limit", properties.limit()),
                configService.intValue("LogAgent", "lookbackHours", properties.lookbackHours())
        );
    }

    private List<String> buildCandidateQueries(String input, List<String> taskQueries, List<String> selectors) {
        Set<String> keywords = new LinkedHashSet<>();
        for (String query : taskQueries) {
            extractKeywords(query).forEach(keywords::add);
        }
        extractKeywords(input).forEach(keywords::add);
        extractTraceIds(input).forEach(keywords::add);
        extractLoggerNames(input).forEach(keywords::add);
        extractKnownPhrases(input).forEach(keywords::add);

        List<String> logqls = new ArrayList<>();
        for (String selector : selectors) {
            for (String keyword : keywords) {
                logqls.add(selector + " |= \"" + escapeLogql(keyword) + "\"");
            }
            logqls.add(selector);
        }
        return logqls;
    }

    private List<String> selectors(String defaultQuery, String input) {
        Set<String> selectors = new LinkedHashSet<>();
        Matcher matcher = SELECTOR_PATTERN.matcher(defaultQuery == null ? "" : defaultQuery);
        if (matcher.find()) {
            selectors.add(matcher.group());
        }
        extractServiceNames(input).forEach(service -> selectors.add("{app=\"" + escapeLogql(service) + "\"}"));
        selectors.add("{app=\"faultscope-demo-service\"}");
        if (selectors.isEmpty()) {
            selectors.add("{app=\"faultscope-demo-service\"}");
        }
        return new ArrayList<>(selectors);
    }

    private List<String> extractTraceIds(String input) {
        List<String> result = new ArrayList<>();
        Matcher matcher = TRACE_ID_PATTERN.matcher(input == null ? "" : input);
        while (matcher.find()) {
            result.add(matcher.group(1) == null ? matcher.group(2) : matcher.group(1));
        }
        return result;
    }

    private List<String> extractLoggerNames(String input) {
        List<String> result = new ArrayList<>();
        Matcher matcher = LOGGER_PATTERN.matcher(input == null ? "" : input);
        while (matcher.find() && result.size() < 5) {
            result.add(matcher.group());
        }
        return result;
    }

    private List<String> extractServiceNames(String input) {
        Set<String> result = new LinkedHashSet<>();
        String text = input == null ? "" : input;
        Matcher bracketMatcher = Pattern.compile("\\[([A-Za-z0-9_.-]+(?:service|app)[A-Za-z0-9_.-]*)]").matcher(text);
        while (bracketMatcher.find()) {
            result.add(bracketMatcher.group(1));
        }
        Matcher wordMatcher = Pattern.compile("\\b([A-Za-z0-9_.-]+(?:service|app)[A-Za-z0-9_.-]*)\\b").matcher(text);
        while (wordMatcher.find() && result.size() < 5) {
            String value = wordMatcher.group(1);
            if (!value.startsWith("com.") && !value.startsWith("org.") && value.length() <= 80) {
                result.add(value);
            }
        }
        return new ArrayList<>(result);
    }

    private List<String> extractKnownPhrases(String input) {
        String text = input == null ? "" : input;
        String lower = text.toLowerCase(Locale.ROOT);
        List<String> result = new ArrayList<>();
        for (String phrase : List.of("abandon connection", "open stackTrace", "OutOfMemoryError",
                "java heap space", "Transaction timed out", "lock wait timeout", "Deadlock found")) {
            if (lower.contains(phrase.toLowerCase(Locale.ROOT))) {
                result.add(phrase);
            }
        }
        return result;
    }

    private List<String> extractKeywords(String input) {
        Set<String> result = new LinkedHashSet<>();
        String text = input == null ? "" : input;
        Matcher spaced = Pattern.compile("(?<![A-Za-z0-9])([A-Za-z][A-Za-z0-9_.-]{2,})(?![A-Za-z0-9])").matcher(text);
        while (spaced.find()) {
            String value = spaced.group(1);
            if (!value.startsWith("com.") && !value.startsWith("org.") && !value.startsWith("http")) {
                result.add(value);
            }
        }
        Matcher camel = Pattern.compile("\\b[A-Z][a-z0-9]+(?:[A-Z][a-z0-9]+)+\\b").matcher(text);
        while (camel.find()) {
            result.add(camel.group());
        }
        return new ArrayList<>(result);
    }

    private String escapeLogql(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private boolean hasLokiEntries(String output) {
        return output != null && output.contains("\"stream\"") && output.contains("\"values\"")
                && !output.contains("\"result\":[]");
    }
}
