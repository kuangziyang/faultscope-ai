package com.example.exceptionagent.evaluator;

/**
 * 证据的证明力强度。
 */
public enum EvidenceStrength {
    /**
     * 代码级事实、时间戳铁证、反证（如正常逻辑被绕过）。
     */
    STRONG,

    /**
     * 间接推断、日志关联、统计结果。
     */
    MODERATE,

    /**
     * 猜测性关联、时序相关但因果不明。
     */
    WEAK
}
