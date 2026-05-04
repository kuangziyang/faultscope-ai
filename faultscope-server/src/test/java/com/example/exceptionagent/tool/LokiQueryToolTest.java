package com.example.exceptionagent.tool;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;

class LokiQueryToolTest {

    @Test
    void translatesSupervisorIntentIntoShortKeywordQueriesAndFallbackSelectors() throws Exception {
        List<String> requestedLogql = new ArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/loki/api/v1/query_range", exchange -> {
            String query = queryParam(exchange.getRequestURI().getRawQuery(), "query");
            requestedLogql.add(query);
            String body = query.equals("{app=\"faultscope-demo-service\"} |= \"DruidDataSource\"")
                    ? """
                    {"status":"success","data":{"resultType":"streams","result":[{"stream":{"app":"faultscope-demo-service"},"values":[["1","DruidDataSource abandon connection"]]}]}}
                    """
                    : """
                    {"status":"success","data":{"resultType":"streams","result":[]}}
                    """;
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.setExecutor(Executors.newSingleThreadExecutor());
        server.start();
        try {
            LokiQueryTool tool = new LokiQueryTool(new LokiProperties(
                    "http://127.0.0.1:" + server.getAddress().getPort(),
                    "{app=\"demo-service\"} |= \"OutOfMemoryError\"",
                    20,
                    24
            ));

            CommandResult result = tool.query("""
                    2026-05-04T13:32:36.450+08:00 ERROR 16916 --- [faultscope-demo-service]
                    com.alibaba.druid.pool.DruidDataSource : abandon connection
                    at com.example.order.OrderService.resetDemoData(OrderService.java:32)
                    """, List.of("DruidDataSource removeAbandonedTimeout", "OrderService.resetDemoData"));

            assertThat(result.success()).isTrue();
            assertThat(result.output()).contains("DruidDataSource abandon connection");
            assertThat(requestedLogql).contains("{app=\"faultscope-demo-service\"} |= \"DruidDataSource\"");
            assertThat(requestedLogql).doesNotContain("{app=\"faultscope-demo-service\"} |= \"DruidDataSource removeAbandonedTimeout\"");
        } finally {
            server.stop(0);
        }
    }

    private String queryParam(String rawQuery, String name) {
        for (String part : rawQuery.split("&")) {
            String[] pair = part.split("=", 2);
            if (pair.length == 2 && pair[0].equals(name)) {
                return URLDecoder.decode(pair[1], StandardCharsets.UTF_8);
            }
        }
        return "";
    }
}
