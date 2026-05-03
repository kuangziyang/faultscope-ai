package com.example.demo;

import com.example.order.OrderService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

@SpringBootApplication(scanBasePackages = "com.example")
public class DemoProblemApplication {
    public static void main(String[] args) {
        SpringApplication.run(DemoProblemApplication.class, args);
    }
}

@Component
class DemoSchemaInitializer implements CommandLineRunner {
    private final JdbcTemplate jdbcTemplate;

    DemoSchemaInitializer(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public void run(String... args) {
        jdbcTemplate.execute("""
                create table if not exists order_item (
                    id bigint primary key,
                    order_id bigint not null,
                    status varchar(32) not null,
                    updated_at timestamp not null default current_timestamp on update current_timestamp
                )
                """);
        jdbcTemplate.update("""
                insert into order_item(id, order_id, status)
                values (1, 10086, 'INIT')
                on duplicate key update status = values(status)
                """);
    }
}

@RestController
@RequestMapping("/demo")
class DemoProblemController {
    private final OrderService orderService;

    DemoProblemController(OrderService orderService) {
        this.orderService = orderService;
    }

    @PostMapping("/reset")
    ResponseEntity<Map<String, Object>> reset() {
        orderService.resetDemoData();
        return ResponseEntity.ok(Map.of(
                "status", "RESET",
                "orderId", 10086,
                "message", "Demo data is ready."
        ));
    }

    @PostMapping("/leak-transaction")
    ResponseEntity<Map<String, Object>> leakTransaction() throws SQLException {
        String lockId = orderService.openLeakedTransaction(10086L);
        return ResponseEntity.ok(Map.of(
                "status", "LOCK_HELD",
                "lockId", lockId,
                "orderId", 10086,
                "message", "A manual transaction updated order_item and is intentionally left open."
        ));
    }

    @PostMapping("/release-leaked-transaction")
    ResponseEntity<Map<String, Object>> releaseLeakedTransaction() {
        int released = orderService.releaseLeakedTransactions();
        return ResponseEntity.ok(Map.of(
                "status", "RELEASED",
                "released", released
        ));
    }

    @PostMapping("/submit-order")
    ResponseEntity<Map<String, Object>> submitOrder() {
        String traceId = "txn-demo-" + UUID.randomUUID();
        orderService.submitOrder(10086L, traceId);
        return ResponseEntity.ok(Map.of(
                "traceId", traceId,
                "status", "PAID"
        ));
    }

    @GetMapping("/mysql-transaction-timeout")
    ResponseEntity<Map<String, Object>> runFullScenario() throws SQLException {
        orderService.resetDemoData();
        String lockId = orderService.openLeakedTransaction(10086L);
        submitOrder();
        return ResponseEntity.ok(Map.of("status", "UNEXPECTED_SUCCESS", "lockId", lockId));
    }
}

@RestControllerAdvice
class DemoExceptionHandler {
    private final LokiLogPusher lokiLogPusher;

    DemoExceptionHandler(LokiLogPusher lokiLogPusher) {
        this.lokiLogPusher = lokiLogPusher;
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Map<String, Object>> handle(Exception exception) {
        String traceId = extractTraceId(exception);
        String stackTrace = stackTrace(exception);
        String log = """
                %s ERROR faultscope-demo-service traceId=%s request=/demo/submit-order
                %s
                """.formatted(Instant.now(), traceId, stackTrace);
        lokiLogPusher.push("faultscope-demo-service", traceId, log);
        return ResponseEntity.internalServerError().body(Map.of(
                "traceId", traceId,
                "error", exception.getClass().getName(),
                "message", exception.getMessage() == null ? "" : exception.getMessage(),
                "log", log
        ));
    }

    private String extractTraceId(Exception exception) {
        Throwable cursor = exception;
        while (cursor != null) {
            if (cursor instanceof DemoTransactionTimeoutException demoException) {
                return demoException.traceId();
            }
            cursor = cursor.getCause();
        }
        return "txn-demo-" + UUID.randomUUID();
    }

    private String stackTrace(Exception exception) {
        StringWriter writer = new StringWriter();
        exception.printStackTrace(new PrintWriter(writer));
        return writer.toString();
    }
}

@Component
class LokiLogPusher {
    private final String lokiBaseUrl;
    private final HttpClient httpClient = HttpClient.newHttpClient();

    LokiLogPusher(@Value("${loki.base-url}") String lokiBaseUrl) {
        this.lokiBaseUrl = lokiBaseUrl;
    }

    void push(String app, String traceId, String log) {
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
