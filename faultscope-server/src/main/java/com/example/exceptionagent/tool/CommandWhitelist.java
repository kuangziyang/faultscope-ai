package com.example.exceptionagent.tool;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

public class CommandWhitelist {

    private static final Set<String> REDIS_ALLOWED = Set.of("INFO", "SLOWLOG", "TTL", "TYPE", "MEMORY", "CLIENT");

    public Optional<String> validate(CommandRequest request) {
        if (containsControlOperator(request.kind(), request.command())) {
            return Optional.of("禁止 shell 控制符");
        }
        return switch (request.kind()) {
            case "mysql" -> validateMysql(request.command());
            case "redis" -> validateRedis(request.command());
            case "logcli" -> validateLogcli(request);
            default -> Optional.of("未知命令类型");
        };
    }

    private Optional<String> validateMysql(String sql) {
        String normalized = sql.stripLeading().toLowerCase(Locale.ROOT);
        boolean readonly = List.of("select", "show", "explain", "describe", "desc").stream()
                .anyMatch(normalized::startsWith);
        if (!readonly) {
            return Optional.of("只允许只读 MySQL 命令");
        }
        return Optional.empty();
    }

    private Optional<String> validateRedis(String command) {
        String first = command.stripLeading().split("\\s+", 2)[0].toUpperCase(Locale.ROOT);
        if (!REDIS_ALLOWED.contains(first)) {
            return Optional.of("不允许的 Redis 诊断命令");
        }
        return Optional.empty();
    }

    private Optional<String> validateLogcli(CommandRequest request) {
        if (request.limit() > 200) {
            return Optional.of("logcli 返回行数过大");
        }
        String since = request.since().toLowerCase(Locale.ROOT);
        if (since.endsWith("h")) {
            int hours = Integer.parseInt(since.substring(0, since.length() - 1));
            if (hours > 24) {
                return Optional.of("logcli 查询范围过大");
            }
        }
        return Optional.empty();
    }

    private boolean containsControlOperator(String kind, String command) {
        boolean hasPipe = command.contains("|");
        if ("logcli".equals(kind)) {
            hasPipe = false;
        }
        return command.contains(";") || command.contains("&&") || command.contains("||")
                || hasPipe || command.contains("`") || command.contains("$(");
    }
}
