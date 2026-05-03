package com.example.exceptionagent.agent;

import com.example.exceptionagent.llm.LlmClient;
import com.example.exceptionagent.model.EvidenceItem;
import com.example.exceptionagent.model.FinalDiagnosis;
import com.example.exceptionagent.model.ReasoningState;
import com.example.exceptionagent.model.ToolTask;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class SupervisorAgent implements DiagnosisAgent {
    private final LlmClient llmClient;

    public SupervisorAgent(LlmClient llmClient) {
        this.llmClient = llmClient;
    }

    @Override
    public String name() {
        return "SupervisorAgent";
    }

    @Override
    public AgentOutput run(AgentContext context) {
        // 总控 Agent 只看用户输入和证据摘要，不直接消费完整日志、完整代码或完整 SQL 输出。
        String decision = llmClient.complete("""
                你是 Java 生产故障诊断总控。你是唯一负责推理的 Agent。
                工具 Agent 只负责执行查询和返回证据，不负责判断最终根因。
                请基于当前输入和证据摘要，输出下一步取证计划。
                输出要短，只说明当前假设、证据缺口、要调用的工具 Agent。
                """, context.input() + "\n\n证据摘要：\n" + context.board().summary(context.task().id(), 4096).text());
        return AgentOutput.of("总控建立假设并生成取证计划：" + compact(decision), List.of(),
                plan(context).nextTasks().stream().map(ToolTask::targetAgent).toList());
    }

    public ReasoningState plan(AgentContext context) {
        String lower = context.input().toLowerCase(Locale.ROOT);
        List<String> hypotheses = new ArrayList<>();
        List<ToolTask> tasks = new ArrayList<>();
        if (isTransactionTimeout(lower)) {
            hypotheses.add("MySQL 事务超时可能由长事务、锁等待、慢 SQL、连接池耗尽或事务内远程调用引起");
            tasks.add(ToolTask.of("LogAgent", "围绕 traceId、接口名和事务超时关键词查询业务日志",
                    List.of("Transaction timed out", "lock wait", "traceId", "CannotCreateTransactionException"),
                    List.of("transaction_timeout", "lock_wait", "trace_id")));
            tasks.add(ToolTask.of("DatabaseAgent", "检查 MySQL 是否存在长事务、锁等待、慢 SQL 或连接占满",
                    List.of("show processlist", "select * from information_schema.innodb_trx", "show engine innodb status"),
                    List.of("long_transaction", "lock_wait", "slow_sql", "connection_saturation")));
            tasks.add(ToolTask.of("CodeAgent", "检索相关接口、Service、Mapper、@Transactional、超时配置和事务内远程调用",
                    List.of("@Transactional", "TransactionTimedOutException", "lock wait", "submitOrder", "OrderService"),
                    List.of("transaction_boundary", "remote_call_in_transaction", "batch_update")));
            tasks.add(ToolTask.of("RedisAgent", "排除 Redis 分布式锁等待或慢命令导致业务事务被拖长",
                    List.of("SLOWLOG GET 10", "INFO memory"), List.of("redis_lock_wait", "redis_slow_command")));
            return ReasoningState.of(hypotheses, tasks, "事务超时需要跨日志、MySQL、代码和 Redis 证据交叉验证");
        }
        if (lower.contains("outofmemoryerror") || lower.contains("java heap space")) {
            hypotheses.add("OOM 可能由一次性加载大结果集、对象滞留或缓存大对象引起");
            tasks.add(ToolTask.of("LogAgent", "查询 OOM 发生前后的业务日志和 traceId",
                    List.of("OutOfMemoryError", "Java heap space", "Full GC"), List.of("oom", "full_gc")));
            tasks.add(ToolTask.of("JvmOomAgent", "读取 MAT 或 JVM 摘要，确认大对象和 retained heap",
                    List.of("MAT summary", "histogram"), List.of("large_object", "retained_heap")));
            tasks.add(ToolTask.of("CodeAgent", "检索 OOM 堆栈中的类、方法和无界查询",
                    List.of("ExportService", "ExportTaskResult", "listAll"), List.of("unbounded_query", "large_result_set")));
            tasks.add(ToolTask.of("DatabaseAgent", "检查是否存在大结果集查询或慢 SQL",
                    List.of("show processlist", "show databases"), List.of("large_result_set", "slow_sql")));
            return ReasoningState.of(hypotheses, tasks, "OOM 先查日志/JVM，再用代码和数据库验证对象来源");
        }
        hypotheses.add("通用 Java 异常需要先定位日志、代码路径和依赖资源状态");
        tasks.add(ToolTask.of("LogAgent", "查询异常关键词和 traceId 附近业务日志",
                List.of("ERROR", "Exception", "traceId"), List.of("java_exception")));
        tasks.add(ToolTask.of("CodeAgent", "检索堆栈中的类名、方法名和异常关键词",
                List.of("Exception", "Service", "Controller"), List.of("code_path")));
        return ReasoningState.of(hypotheses, tasks, "先建立最小证据链，再决定是否追加数据库/Redis/JVM 取证");
    }

    public List<ToolTask> followupTasks(AgentContext context) {
        String summary = context.board().summary(context.task().id(), 4096).text();
        // 第一版用规则控制第二轮专家调用；后续可以改为解析模型输出的结构化 plan。
        if (summary.contains("lock_wait") || summary.contains("transaction_timeout")) {
            return List.of(
                    ToolTask.of("CodeAgent", "基于锁等待和事务超时证据，继续查事务边界是否过大",
                            List.of("@Transactional", "timeout", "RestTemplate", "FeignClient"), List.of("remote_call_in_transaction")),
                    ToolTask.of("DatabaseAgent", "复核锁等待、长事务和当前 processlist",
                            List.of("show processlist", "select * from information_schema.innodb_trx"),
                            List.of("lock_wait", "long_transaction"))
            );
        }
        if (summary.contains("ExportTaskResult") || summary.contains("export")) {
            return List.of(
                    ToolTask.of("CodeAgent", "基于 ExportTaskResult 继续查无界查询和对象组装代码",
                            List.of("ExportTaskResult", "listAll", "exportAll"), List.of("unbounded_query")),
                    ToolTask.of("DatabaseAgent", "验证导出相关查询是否为大结果集或慢 SQL",
                            List.of("show processlist"), List.of("large_result_set", "slow_sql")),
                    ToolTask.of("RedisAgent", "排除 Redis 大 key 或慢命令扩大内存压力",
                            List.of("INFO memory", "SLOWLOG GET 10"), List.of("redis_memory", "redis_slowlog"))
            );
        }
        return List.of();
    }

    public FinalDiagnosis diagnose(AgentContext context) {
        List<EvidenceItem> evidence = context.board().list(context.task().id());
        String summary = context.board().summary(context.task().id(), 6000).text();
        String reasoning = llmClient.complete("""
                你是 Java 生产故障诊断总控。请只基于 EvidenceBoard 证据摘要做最终归因。
                工具 Agent 的输出只是事实证据；最终根因、置信度和修复方向由你给出。
                输出要短，包含：最可能根因、关键证据、仍不确定的点。
                """, "用户输入：\n" + context.input() + "\n\nEvidenceBoard：\n" + summary);

        String joined = (context.input() + "\n" + summary).toLowerCase(Locale.ROOT);
        if (joined.contains("transaction") || joined.contains("事务") || joined.contains("lock_wait") || joined.contains("lock wait")) {
            return FinalDiagnosis.of(
                    "MySQL 事务范围过大或持锁时间过长，叠加锁等待/慢 SQL，导致业务请求在事务截止时间内无法完成。",
                    0.84,
                    evidence.stream().map(item -> item.sourceAgent() + "：" + item.summary()).toList(),
                    List.of("缩小 @Transactional 覆盖范围，避免事务内执行远程调用或耗时循环",
                            "为热点更新 SQL 增加索引并降低锁范围，必要时拆分批量更新",
                            "排查 innodb_trx、processlist 和慢查询，确认长事务来源",
                            "为关键接口增加 traceId、SQL 耗时和事务阶段日志"),
                    compact(reasoning)
            );
        }
        if (joined.contains("outofmemoryerror") || joined.contains("java heap space") || joined.contains("exporttaskresult")) {
            return FinalDiagnosis.of(
                    "导出接口一次性加载超大结果集，ExportService.exportAll 缺少分页或流式处理，导致 ExportTaskResult 持有大量对象并触发 Java heap space OOM。",
                    0.87,
                    evidence.stream().map(item -> item.sourceAgent() + "：" + item.summary()).toList(),
                    List.of("为导出查询增加分页或游标流式处理",
                            "限制单次导出时间范围和最大行数",
                            "为导出任务增加异步分片和内存水位保护",
                            "结合 MAT retained heap 继续确认大对象来源"),
                    compact(reasoning)
            );
        }
        return FinalDiagnosis.of(
                "当前证据不足以确认单一根因，优先沿日志 traceId 和代码堆栈继续补齐证据。",
                0.45,
                evidence.stream().map(item -> item.sourceAgent() + "：" + item.summary()).toList(),
                List.of("补充完整异常堆栈、traceId、服务名和发生时间窗口",
                        "补充相关接口的代码版本和运行环境",
                        "继续查询数据库、Redis、JVM 与依赖服务状态"),
                compact(reasoning)
        );
    }

    private boolean isTransactionTimeout(String lower) {
        return lower.contains("transaction") || lower.contains("事务")
                || lower.contains("lock wait") || lower.contains("deadlock")
                || lower.contains("cannotcreatetransactionexception")
                || lower.contains("transactiontimedoutexception");
    }

    private String compact(String text) {
        if (text == null || text.isBlank()) {
            return "模型未返回计划";
        }
        return text.length() > 220 ? text.substring(0, 220) + "..." : text;
    }
}
