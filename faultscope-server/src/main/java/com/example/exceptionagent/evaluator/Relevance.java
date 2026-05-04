package com.example.exceptionagent.evaluator;

/**
 * 证据对假设的相关性评级。
 */
public enum Relevance {
    /**
     * 证据直接证明或证伪假设（如源码中明确没有 close() 调用）。
     */
    DIRECT,

    /**
     * 证据间接相关，可能是后果或旁证（如 GC 发生在连接泄露之后）。
     */
    INDIRECT,

    /**
     * 证据与假设无关。
     */
    NEUTRAL,

    /**
     * 证据与假设矛盾。
     */
    CONTRADICT
}