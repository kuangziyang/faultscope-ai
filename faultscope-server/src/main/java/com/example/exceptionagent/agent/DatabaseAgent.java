package com.example.exceptionagent.agent;

import com.example.exceptionagent.model.EvidenceItem;
import com.example.exceptionagent.agentscope.FaultScopeToolkits;
import com.example.exceptionagent.agentscope.ReActDomainAgentRunner;
import com.example.exceptionagent.tool.CommandResult;
import com.example.exceptionagent.tool.ContainerCliTool;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class DatabaseAgent implements DiagnosisAgent {
    private static final Logger log = LoggerFactory.getLogger(DatabaseAgent.class);
    private final ContainerCliTool cliTool;
    private final ReActDomainAgentRunner reActRunner;

    public DatabaseAgent(ContainerCliTool cliTool) {
        this(cliTool, null);
    }

    public DatabaseAgent(ContainerCliTool cliTool, ReActDomainAgentRunner reActRunner) {
        this.cliTool = cliTool;
        this.reActRunner = reActRunner;
    }

    @Override
    public String name() {
        return "DatabaseAgent";
    }

    @Override
    public AgentOutput run(AgentContext context) {
        log.info("MySQL 取证开始：taskId={} objective={}", context.task().id(), objective(context));
        if (reActRunner != null) {
            return reActRunner.run(name(), "database", "agentscope-mysql-tool", """
                    可用工具 mysql_readonly 只能执行 SELECT、SHOW、EXPLAIN 等只读 SQL。
                    你的任务只有一个：证明数据库侧是否存在锁、长事务、连接耗尽或慢 SQL 这些事实。
                    你需要自己决定 processlist、innodb_trx、innodb status、连接数或锁等待怎么查。
                    你不能根据数据库现象直接断定代码哪一段有问题，跨域归因为总控负责。
                    """, FaultScopeToolkits.database(cliTool), context);
        }
        List<String> commands = context.toolTask() == null || context.toolTask().queries().isEmpty()
                ? defaultQueries()
                : context.toolTask().queries();
        List<CommandResult> results = commands.stream().map(cliTool::mysql).toList();
        log.info("MySQL 取证完成：taskId={} commandCount={} successCount={}",
                context.task().id(), commands.size(), results.stream().filter(CommandResult::success).count());
        if (!results.isEmpty() && results.getFirst().success()) {
            String output = formatCommandOutput(commands, results);
            List<String> signals = detectSignals(toolTaskText(context) + "\n" + output);
            EvidenceItem evidence = EvidenceItem.create(context.task().id(), name(), "mysql-container-cli", "database",
                    "NEUTRAL", List.<String>of(), List.<String>of(),
                    "真实 MySQL CLI 取证完成，任务：" + objective(context),
                    trim(output, 3500),
                    trim(output, 500),
                    signals, 0.80);
            return AgentOutput.of("真实 MySQL 取证完成：" + objective(context), List.of(evidence), List.of());
        }
        String failedOutput = formatCommandOutput(commands, results);
        EvidenceItem evidence = EvidenceItem.create(context.task().id(), name(), "mysql-cli", "database",
                "INSUFFICIENT", List.<String>of(), List.<String>of(),
                "真实 MySQL CLI 查询失败，任务：" + objective(context),
                failedOutput,
                trim(failedOutput, 500),
                List.of("mysql_query_failed"), 0.35);
        return AgentOutput.of("MySQL 真实取证失败", List.of(evidence), List.of());
    }

    private List<String> detectSignals(String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        List<String> signals = new ArrayList<>(List.of("real_mysql", "readonly_query"));
        if (lower.contains("lock wait") || lower.contains("waiting for table")
                || lower.contains("waiting for record lock") || lower.contains("lock_wait")) {
            signals.add("lock_wait");
        }
        if (lower.contains("trx_started") || lower.contains("running")) {
            signals.add("long_transaction");
        }
        if (lower.contains("slow") || lower.contains("timeout")) {
            signals.add("slow_sql");
        }
        if (lower.contains("too many connections")) {
            signals.add("connection_saturation");
        }
        return signals;
    }

    private String objective(AgentContext context) {
        return context.toolTask() == null ? "检查 MySQL 状态" : context.toolTask().objective();
    }

    private String toolTaskText(AgentContext context) {
        if (context.toolTask() == null) {
            return "";
        }
        return """
                objective=%s
                taskKind=%s
                queries=%s
                expectedSignals=%s
                evidenceGaps=%s
                acceptanceCriteria=%s
                """.formatted(context.toolTask().objective(), context.toolTask().taskKind(),
                context.toolTask().queries(), context.toolTask().expectedSignals(),
                context.toolTask().evidenceGaps(), context.toolTask().acceptanceCriteria());
    }

    private List<String> defaultQueries() {
        return List.of(
                "select version()",
                "show processlist",
                "select trx_id, trx_state, trx_started, trx_mysql_thread_id, trx_query from information_schema.innodb_trx",
                "show engine innodb status"
        );
    }

    private String formatCommandOutput(List<String> commands, List<CommandResult> results) {
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < results.size(); i++) {
            builder.append("$ ").append(commands.get(i)).append('\n').append(results.get(i).output()).append('\n');
        }
        return builder.toString();
    }

    private String trim(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() > max ? value.substring(0, max) + "..." : value;
    }
}
