package com.example.exceptionagent.core;

public enum TaskStatus {
    CREATED,
    INPUT_PARSED,
    PLANNING,
    COLLECTING_EVIDENCE,
    REASONING,
    REPORTING,
    NEED_USER_INPUT,
    COMPLETED,
    FAILED
}
