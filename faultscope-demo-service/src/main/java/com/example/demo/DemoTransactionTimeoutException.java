package com.example.demo;

public class DemoTransactionTimeoutException extends RuntimeException {
    private final String traceId;

    public DemoTransactionTimeoutException(String traceId, String message, Throwable cause) {
        super(message, cause);
        this.traceId = traceId;
    }

    public String traceId() {
        return traceId;
    }
}
