package com.example.exceptionagent.agent;

import com.example.exceptionagent.model.EvidenceItem;
import com.example.exceptionagent.tool.CommandResult;
import com.example.exceptionagent.tool.ContainerCliTool;
import com.example.exceptionagent.tool.DemoToolGateway;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class DatabaseAgent implements DiagnosisAgent {
    private final DemoToolGateway tools;
    private final ContainerCliTool cliTool;

    public DatabaseAgent(DemoToolGateway tools, ContainerCliTool cliTool) {
        this.tools = tools;
        this.cliTool = cliTool;
    }

    @Override
    public String name() {
        return "DatabaseAgent";
    }

    @Override
    public AgentOutput run(AgentContext context) {
        CommandResult version = cliTool.mysql("select version()");
        CommandResult processlist = cliTool.mysql("show processlist");
        CommandResult trx = cliTool.mysql("select trx_id, trx_state, trx_started, trx_mysql_thread_id, trx_query from information_schema.innodb_trx");
        CommandResult innodb = cliTool.mysql("show engine innodb status");
        if (version.success() && processlist.success()) {
            String output = version.output() + "\n" + processlist.output() + "\n" + trx.output() + "\n" + innodb.output();
            List<String> signals = detectSignals(context.input() + "\n" + output);
            EvidenceItem evidence = EvidenceItem.create(context.task().id(), name(), "mysql-container-cli", "database",
                    "真实 MySQL CLI 取证完成，任务：" + objective(context), trim(output, 3500), signals, 0.80);
            return AgentOutput.of("真实 MySQL 取证完成：" + objective(context), List.of(evidence), List.of());
        }
        EvidenceItem evidence = EvidenceItem.create(context.task().id(), name(), "mysql-cli", "database",
                "真实 MySQL CLI 查询失败，任务：" + objective(context), version.output() + "\n" + processlist.output() + "\n" + trx.output(),
                List.of("mysql_query_failed"), 0.35);
        return AgentOutput.of("MySQL 真实取证失败", List.of(evidence), List.of());
    }

    private List<String> detectSignals(String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        List<String> signals = new ArrayList<>(List.of("real_mysql", "readonly_query"));
        if (lower.contains("lock wait") || lower.contains("waiting for") || lower.contains("lock_wait")) {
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

    private String trim(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() > max ? value.substring(0, max) + "..." : value;
    }
}
