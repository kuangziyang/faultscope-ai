package com.example.exceptionagent.knowledge;

import org.springframework.stereotype.Component;
import java.util.*;

@Component
public class DefaultKnowledgeGraph implements KnowledgeGraph {

    private final List<HypothesisTemplate> templates;

    public DefaultKnowledgeGraph() {
        this.templates = List.of(
                new HypothesisTemplate(
                        "oom-heap",
                        "H1: JVM 堆内存耗尽 (Heap OOM)",
                        Set.of("outofmemoryerror", "heap", "memory", "oom"),
                        Set.of("oom"),
                        List.of("MAT 分析结果", "大对象类名", "泄漏路径"),
                        List.of("MAT 确认泄漏对象", "代码定位泄漏点")
                ),
                new HypothesisTemplate(
                        "oom-gc",
                        "H1: GC overhead 限制",
                        Set.of("gc", "overhead", "excessive"),
                        Set.of("oom"),
                        List.of("GC 日志", "GC 频率"),
                        List.of("GC 时间占比 > 80%", "Full GC 频繁")
                ),
                new HypothesisTemplate(
                        "lock-timeout",
                        "H1: 数据库锁等待超时",
                        Set.of("lock", "wait", "timeout", "innodb"),
                        Set.of("database"),
                        List.of("锁等待视图", "事务状态", "慢 SQL"),
                        List.of("innodb_lock_waits 存在记录", "事务持有锁 > 5s")
                ),
                new HypothesisTemplate(
                        "connection-pool",
                        "H1: 连接池耗尽",
                        Set.of("connection", "pool", "exhausted", "hikari"),
                        Set.of("database"),
                        List.of("连接池配置", "活跃连接数"),
                        List.of("活跃连接 >= 最大连接", "连接等待线程 > 0")
                ),
                new HypothesisTemplate(
                        "redis-timeout",
                        "H1: Redis 操作超时",
                        Set.of("redis", "timeout", "connection"),
                        Set.of("cache"),
                        List.of("Redis 慢日志", "网络延迟"),
                        List.of("slowlog 存在相关 key", " latency > 1s")
                )
        );
    }

    @Override
    public Optional<HypothesisTemplate> match(ExtractedSignals signals) {
        return templates.stream()
                .filter(t -> t.matches(signals))
                .findFirst();
    }

    @Override
    public Optional<HypothesisTemplate> matchParent(ExtractedSignals signals) {
        Map<String, Long> parentCounts = new HashMap<>();
        for (HypothesisTemplate template : templates) {
            if (template.matches(signals)) {
                for (String parentId : template.parentIds()) {
                    parentCounts.merge(parentId, 1L, Long::sum);
                }
            }
        }
        return parentCounts.entrySet().stream()
                .max(Map.Entry.comparingByValue())
                .filter(e -> e.getValue() >= 2)
                .flatMap(e -> templates.stream().filter(t -> t.id().equals(e.getKey())).findFirst());
    }

    @Override
    public FallbackLayer getFallbackLayer(ExtractedSignals signals) {
        if (match(signals).isPresent()) return FallbackLayer.LAYER_1_EXACT;
        if (matchParent(signals).isPresent()) return FallbackLayer.LAYER_2_PARENT;
        if (hasDomainKeywords(signals)) return FallbackLayer.LAYER_3_DOMAIN;
        return FallbackLayer.LAYER_4_UNIVERSAL;
    }

    private boolean hasDomainKeywords(ExtractedSignals signals) {
        Set<String> domainKeywords = Set.of("error", "exception", "timeout", "fail", "null", "memory", "cpu");
        return signals.signals().stream()
                .anyMatch(s -> domainKeywords.contains(s.toLowerCase()));
    }
}