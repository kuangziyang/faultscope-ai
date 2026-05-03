package com.example.demo;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.Map;

@SpringBootApplication
public class DemoProblemApplication {
    public static void main(String[] args) {
        SpringApplication.run(DemoProblemApplication.class, args);
    }
}

@RestController
class DemoProblemController {
    private final LokiLogPusher lokiLogPusher;

    DemoProblemController(LokiLogPusher lokiLogPusher) {
        this.lokiLogPusher = lokiLogPusher;
    }

    @GetMapping("/demo/mysql-transaction-timeout")
    ResponseEntity<Map<String, String>> mysqlTransactionTimeout() {
        String traceId = "txn-demo-20260503-001";
        String log = """
                2026-05-03 01:23:45.912 ERROR faultscope-demo-service traceId=%s request=/orders/submit
                org.springframework.transaction.TransactionTimedOutException: Transaction timed out: deadline exceeded after 30s
                    at org.springframework.transaction.support.ResourceHolderSupport.checkTransactionTimeout(ResourceHolderSupport.java:155)
                    at com.example.order.OrderService.submitOrder(OrderService.java:87)
                    at com.example.order.OrderController.submit(OrderController.java:42)
                Caused by: java.sql.SQLException: Lock wait timeout exceeded; try restarting transaction
                    SQL: update order_item set status='PAID' where order_id=10086
                    MySQL: trx_state=LOCK WAIT, blocking_table=order_item, wait_seconds=28
                Business clue: @Transactional method submitOrder calls InventoryClient.reserve before batch update.
                """.formatted(traceId);
        lokiLogPusher.push("faultscope-demo-service", traceId, log);
        return ResponseEntity.internalServerError().body(Map.of(
                "traceId", traceId,
                "error", "Transaction timed out",
                "message", log
        ));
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
        } catch (IOException e) {
            throw new IllegalStateException("Push log to Loki failed: " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Push log to Loki interrupted", e);
        }
    }

    private String escape(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n");
    }
}
