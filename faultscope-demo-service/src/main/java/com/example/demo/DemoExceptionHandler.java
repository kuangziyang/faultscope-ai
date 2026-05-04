package com.example.demo;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

@RestControllerAdvice
public class DemoExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(DemoExceptionHandler.class);

    @ExceptionHandler(Exception.class)
    ResponseEntity<Map<String, Object>> handle(Exception exception) {
        String traceId = extractTraceId(exception);
        String log = """
                %s ERROR faultscope-demo-service traceId=%s request=/demo/submit-order
                %s
                """.formatted(Instant.now(), traceId, stackTrace(exception));
        DemoExceptionHandler.log.error("faultscope-demo-service traceId={} request=/demo/submit-order", traceId, exception);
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
