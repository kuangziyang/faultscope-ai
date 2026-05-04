package com.example.demo;

import com.example.order.OrderService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.sql.SQLException;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/demo")
public class DemoProblemController {
    private final OrderService orderService;

    public DemoProblemController(OrderService orderService) {
        this.orderService = orderService;
    }

    @PostMapping("/reset")
    ResponseEntity<Map<String, Object>> reset() throws SQLException {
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
